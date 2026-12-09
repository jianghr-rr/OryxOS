# Phase 0 Research: 插件化 Agent 运行时注册与一致性告警

## 1. 现状与依赖核查

- **`oryxos-core` 零框架边界**：经检查 `oryxos-core` 源码，核心模块仅依赖 JDK 21、SLF4J、SnakeYAML（封装在 `SafeYaml`），不依赖 Spring。所有调度框架适配位于 `oryxos-boot` 的 `SpringScheduleAdapter`。
- **现有 `AgentCatalog`**：当前使用不可变 `List<Entry>`，通过静态工厂 `load(WorkspaceHandle, RuntimeConfig, Map<String, String>, Redactor)` 扫描 `agents/*/AGENT.md`，随后通过链式 `validateTools(...)` 和 `validateSchedules(...)` 返回新实例。尚无运行时注册方法，也未保留校验上下文。
- **现有 `AgentDefinitionReader`**：负责解析 `AGENT.md` YAML frontmatter 并派生不可变 `AgentProfile`。非法配置统一抛出 `OryxError("CONFIG_INVALID", "Invalid ...")`。
- **现有 `ScheduleCoordinator`**：当前 `definitions` 为不可变 `Map`，仅在构造函数传入；`registrations` 已作为活动定时任务句柄表存在（`Map<String, ScheduleTimer.Registration>`），并在 `refreshTimers()` 中基于 `store.states()` 与 `definitions` 维护定时器注册。
- **现有 `ContextLoader`**：每次 `load(ExecutionContext)` 均直接从磁盘热读 `AGENT.md` 正文，不缓存；第 17 节 `ContextLoaderTest` 已覆盖无缓存回归。

## 2. 关键设计决策

### Decision 1: `AgentCatalog` 运行时注册与启动校验复用机制
- **Decision**: 将 `AgentCatalog` 内部存储升级为 `ConcurrentSkipListMap<String, Entry>`（兼顾线程安全与字母序确定性），并保存不可变校验上下文（`WorkspaceHandle`、`RuntimeConfig`、`SecretResolver`、`Redactor`、`ToolRegistryPort`、`Predicate<String> serverAvailable`、`Predicate<String> validCron`）。新增两个运行时注册入口：
  - `register(Path agentDefinitionFile)`：直接调用 `AgentDefinitionReader.derive(...)` 派生 `AgentProfile`，再复用共享工具/定时校验逻辑，最后原子写入目录；
  - `register(AgentProfile profile)`：直接调用与 `derive(...)` / `validateTools(...)` / `validateSchedules(...)` 相同的共享校验方法（校验 `provider` 存在且可用、工具与 MCP 可用、cron 有效），再检查 `required_tools` 一致性，最后原子写入目录。
- **Rationale**: 无论是基于磁盘 `AGENT.md` 文件还是内存构造的 `AgentProfile`，启动路径与运行时路径执行的都是同一段校验代码，确保非法定义抛出完全相同的 `OryxError`（类型、错误码、错误消息逐字一致），且校验失败不污染已有目录条目。
- **Alternatives considered**:
  - 另建新类 `ProfileRegistry` 包装 `AgentCatalog` → 被否决，违反软门禁“不新增多余对外抽象”及 008~014 边界对齐原则。

### Decision 2: `ScheduleCoordinator.registerProfile(AgentProfile)` 句柄留存与复用
- **Decision**: 将 `ScheduleCoordinator.definitions` 改为线程安全的 `ConcurrentHashMap<String, ScheduleDefinition>`，新增 `registerProfile(AgentProfile profile)` 方法：
  1. 在 `synchronized (registrations)` 临界区内检查 `closed`；
  2. 为 `profile.schedules()` 派生新的 `ScheduleDefinition` 列表；
  3. 清理该 `profile.name()` 之前已注册但本次被移除或变更的旧定义及旧 `ScheduleTimer.Registration` 句柄（先取消旧句柄再替换，避免句柄泄漏）；
  4. 写入新定义后调用与 `initialize()` 完全相同的 `store.reconcile(List.copyOf(definitions.values()), time.instant())` 与 `refreshTimers()`。
  同时提供包内只读访问方法 `Map<String, ScheduleTimer.Registration> scheduledTasks()` 供同包测试验证句柄表状态。
- **Rationale**: 运行时注册与启动初始化共享同一套持久化对账与定时器登记逻辑；重复注册同一 Agent 时安全替换句柄不泄漏；为第 30 节 `unregisterProfile` / `PUT` / `DELETE` 预留清晰句柄基础。
- **Alternatives considered**:
  - 只往 `registrations` put 不调用 `store.reconcile` → 被否决，会导致 `refreshTimers()` 看不到新任务的 `ScheduleState` 而无法真正登记定时器，且违背持久态与定义一致的既有契约。

### Decision 3: `required_tools` 一致性检查落位与安全边界
- **Decision**: 在 `oryxos-core` 的 `io.github.oryxlabs.oryxos.core.agent` 包内新增 package-private 类 `SkillConsistencyChecker`，在 `AgentDefinitionReader.derive(...)` 与 `AgentCatalog.register(AgentProfile)` 中调用：
  - 检查来源：① `AGENT.md` frontmatter 可选字段 `required_tools`；② `AGENT.md` 同级 `skills/*.md` 子指令文件的 YAML frontmatter `required_tools`；
  - 安全边界：拒绝符号链接、校验 `toRealPath().startsWith(agentDirRealPath)`、限制单文件 1 MiB、对无 frontmatter 的纯正文 markdown 静默跳过、对格式损坏的 YAML 记录告警不阻断；
  - 行为契约：将 `required_tools` 与 `AgentProfile.tools()` 比对，发现缺失工具时使用 SLF4J `LOG.warn(...)` 输出 Agent 名、来源文件名及缺失工具列表；只告警不自动放权、不抛异常阻断合法 Agent。
- **Rationale**: 完美适配“一个目录 = 一个 Agent（`AGENT.md` + `skills/*.md`）”模型，同时满足课件“缺失工具产生明确告警”的验收点与安全防穿越要求。
- **Alternatives considered**:
  - 缺失工具直接抛异常阻断加载 → 被否决，课件明确要求“缺失告警”，且业务方有时会先写好 Skill 草稿再逐步放开工具权限。
