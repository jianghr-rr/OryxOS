# Data Model: 插件化 Agent 定义与运行时注册

本节不新增或修改 SQLite 数据库表结构，仅在核心内存领域对象上扩展运行时可变注册状态与一致性诊断逻辑。

## 1. `AgentCatalog`（运行态 Agent 目录）

- **底层索引**: `ConcurrentSkipListMap<String, Entry> entries`（按 Agent 名称字典序排列，线程安全）
- **不可变校验上下文**:
  - `WorkspaceHandle workspace`（可空，仅当通过 `load(...)` 构造时存在）
  - `RuntimeConfig config`（可空，用于校验 `provider.name` 存在且可用）
  - `SecretResolver secrets`（可空，用于 `register(Path)` 解析引用）
  - `Redactor redactor`（用于脱敏）
  - `ToolRegistryPort tools`（可选，通过 `validateTools` 绑定）
  - `Predicate<String> serverAvailable`（可选，通过 `validateTools` 绑定）
  - `Predicate<String> validCron`（可选，通过 `validateSchedules` 绑定）
- **状态转换**:
  - 启动 `load(...)` → 逐目录调用 `AgentDefinitionReader.derive(...)` → 失败记为 `Entry(name, null, ConfigDiagnostics)`，成功记为 `Entry(name, profile, null)`。
  - 运行时 `register(Path)` / `register(AgentProfile)` → 执行同一套校验；校验失败直接抛出 `OryxError`，**不修改** `entries`；校验成功原子 `entries.put(profile.name(), new Entry(profile.name(), profile, null))`。

## 2. `ScheduleCoordinator`（运行态定时协调器）

- **核心状态**:
  - `Map<String, ScheduleDefinition> definitions`（升级为 `ConcurrentHashMap<String, ScheduleDefinition>`）
  - `Map<String, ScheduleTimer.Registration> registrations`（活动定时句柄表，key 为 `<agentName>:<localScheduleId>`）
  - `Map<String, Object> generations`（代际令牌，防已取消回调延迟串扰）
- **状态转换**:
  - 启动 `initialize()` → `store.reconcile(allDefinitions, now)` → `refreshTimers()` → 对满足 `automatic && enabled && configuredPresent` 的定义登记句柄至 `registrations`。
  - 运行时 `registerProfile(AgentProfile)` → 替换该 Agent 的 `definitions`（对定义变更或移除的旧任务先关闭旧句柄并移除代际令牌）→ `store.reconcile(allDefinitions, now)` → `refreshTimers()`。

## 3. `SkillConsistencyChecker`（包内只读诊断工具）

- **输入**: `AgentProfile profile` + 可选 `Map<String, Object> agentFrontmatter`
- **扫描范围**:
  - `AGENT.md` frontmatter 的 `required_tools`（可选）
  - `<agentDir>/skills/*.md`（非符号链接、位于 `<agentDir>` 真实路径内、大小 <= 1 MiB）的 YAML frontmatter `required_tools`（可选）
- **输出**: `List<Finding>`（每条包含 `agentName`, `source`, `missingTools`）并逐条输出 SLF4J `WARN` 日志；无缺失则不输出告警。
