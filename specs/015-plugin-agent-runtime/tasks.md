# Tasks: 插件化 Agent 定义与运行时注册能力

**Input**: Design documents from `/specs/015-plugin-agent-runtime/`
**Prerequisites**: plan.md (required), spec.md (required for user stories), research.md, data-model.md, contracts/

**Tests**: 本节包含课件“验收 harness”明确要求的 3 个核心测试类（`ProfileRegistryRuntimeTest`、`AgentSchedulerRegisterTest`、`SkillConsistencyTest`），严格遵循 harness 先行 / 伴随实现落地原则，全部测试方法使用语义等价英文名并通过 `@DisplayName` 保留课件原文。

**Organization**: 按用户故事（US1 → US2 → US3 → US4 → Polish）组织，确保每个故事可独立实现与验证。

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4)
- Include exact file paths in descriptions

---

## Phase 1: Setup & Baseline Verification

**Purpose**: 确认工作区基线与依赖边界，无需新增任何第三方依赖。

- [X] T001 确认 `oryxos-core` 零 Spring 依赖边界并运行 `mvn -pl oryxos-core test-compile` 验证现有基线在 `015-lesson29-plugin-agent` 分支上正常编译

---

## Phase 2: User Story 1 - 运行时注册新 Agent 且与启动加载共用同一套校验 (Priority: P1) 🎯 MVP

**Goal**: 为 `AgentCatalog` 补齐线程安全的运行时注册方法 `register(Path)` 与 `register(AgentProfile)`，与启动扫描 `load(...)` 及 `AgentDefinitionReader.derive(...)` 复用同一段校验逻辑，保证非法定义在两条路径下抛出完全一致的 `OryxError` 类型、错误码与消息。

**Independent Test**: 离线运行 `mvn -pl oryxos-core test -Dtest=ProfileRegistryRuntimeTest`，验证运行时注册后立即 `require()` 可见、非法定义在启动与运行时路径报错完全一致、校验失败不污染已有条目。

### Tests for User Story 1 (Harness 先行)

- [X] T002 [P] [US1] 新增核心验收测试类 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/ProfileRegistryRuntimeTest.java`（打 `@Tag("us1-contract")`），包含：运行时注册后立即 `require()` 可见、**关键回归测试** `runtimeRegistrationAndStartupLoad_shareExactSameValidation`（`@DisplayName("运行时注册与启动加载_必须是同一套校验")` 覆盖 `register(Path)` 与 `register(AgentProfile)` 双路径对比 `AgentDefinitionReader.derive`）、非法定义不污染已有条目、同名合法更新原子生效

### Implementation for User Story 1

- [X] T003 [US1] 在 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentDefinitionReader.java` 中抽出包内可复用的 `validateProvider(RuntimeConfig, String)` 校验入口，供启动 `derive(...)` 与运行时 `AgentCatalog.register(AgentProfile)` 共用，确保错误码与错误消息逐字一致
- [X] T004 [US1] 重构 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentCatalog.java`：内部条目升级为 `ConcurrentSkipListMap<String, Entry>`、保留不可变校验上下文（`WorkspaceHandle`、`RuntimeConfig`、`SecretResolver`、`Redactor`、`ToolRegistryPort`、`serverAvailable`、`validCron`），抽出共享校验 helper，并新增 `public AgentProfile register(Path agentDefinitionFile)` 与 `public void register(AgentProfile profile)`
- [X] T005 [US1] 运行 `mvn -pl oryxos-core test -Dtest=ProfileRegistryRuntimeTest,AgentCatalogContractTest` 验证 US1 全部通过且既有 `AgentCatalogContractTest` 零回归

**Checkpoint**: User Story 1 独立可测且通过。

---

## Phase 3: User Story 2 - 运行时为单个 Agent 注册定时任务并留存句柄 (Priority: P1)

**Goal**: 为 `ScheduleCoordinator` 补齐 `registerProfile(AgentProfile)` 方法，与启动 `initialize()` 复用同一段对账与定时注册逻辑，在 `registrations` 句柄表中留存活动定时任务句柄，支持重复注册安全替换且不泄漏旧句柄。

**Independent Test**: 离线运行 `mvn -pl oryxos-core test -Dtest=AgentSchedulerRegisterTest`，验证注册后句柄表 `scheduledTasks()` 包含对应句柄、底层 `ScheduleTimer` 收到的 `cron` 与 `ZoneId` 与配置一致、禁用任务不登记句柄、重复注册关闭旧句柄。

### Tests for User Story 2 (Harness 先行)

- [X] T006 [P] [US2] 新增核心验收测试类 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/AgentSchedulerRegisterTest.java`（打 `@Tag("us5-schedules")`），覆盖：`registerProfile` 后句柄表留存活动句柄且 `ScheduleTimer.register` 收到的 `cron`/时区与配置一致、禁用任务不登记活动句柄、空定时列表不影响已有任务、重复注册同一 Agent 时更新句柄并关闭旧句柄

### Implementation for User Story 2

- [X] T007 [US2] 更新 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java`：将 `definitions` 升级为 `ConcurrentHashMap<String, ScheduleDefinition>`，新增 `public void registerProfile(AgentProfile profile)`（在 `synchronized (registrations)` 内校验 `closed`、清理该 Agent 变更/移除的旧定义及旧句柄、更新定义并复用 `store.reconcile(...)` 与 `refreshTimers()`），并提供包内只读视图 `Map<String, ScheduleTimer.Registration> scheduledTasks()`
- [X] T008 [US2] 运行 `mvn -pl oryxos-core test -Dtest=AgentSchedulerRegisterTest,AgentSchedulerTest` 验证 US2 全部通过且第 25 节 `AgentSchedulerTest` 零回归

**Checkpoint**: User Story 2 独立可测且通过。

---

## Phase 4: User Story 3 - Skill 所需工具与 Agent 授权工具的一致性告警 (Priority: P1)

**Goal**: 在 Agent 启动加载与运行时注册链路中扫描 `AGENT.md`（可选）及 `skills/*.md` 子指令的 `required_tools`，与 `AgentProfile.tools()` 比对并在存在缺失授权工具时输出明确 SLF4J `WARN` 日志，同时严守防符号链接/防目录穿越与最小权限边界（仅告警不越权授权）。

**Independent Test**: 离线运行 `mvn -pl oryxos-core test -Dtest=SkillConsistencyTest`，验证 `required_tools` 缺失工具时捕获到明确 WARN 日志、工具全部授权时不产生告警、不越权修改 `profile.tools()`、符号链接/越界文件被安全忽略。

### Tests for User Story 3 (Harness 先行)

- [X] T009 [P] [US3] 新增核心验收测试类 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/SkillConsistencyTest.java`（打 `@Tag("us1-contract")`），使用 Logback `ListAppender` 覆盖：`skills/*.md` 与 `AGENT.md` 的 `required_tools` 含未授权工具时产生明确 WARN 告警且不扩展 `profile.tools()`、全部已授权时不产生告警、无 frontmatter 纯正文子指令安全跳过、符号链接/越界文件安全隔离

### Implementation for User Story 3

- [X] T010 [US3] 新增包内工具类 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/SkillConsistencyChecker.java`（package-private），实现安全扫描 `AGENT.md` 与 `<agentDir>/skills/*.md` frontmatter `required_tools` 并与 `AgentProfile.tools()` 比对，缺失时输出明确 SLF4J `WARN` 日志（防符号链接、防目录穿越、1 MiB 大小限制、格式容错）
- [X] T011 [US3] 在 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentDefinitionReader.java` 的 `derive(...)` 与 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentCatalog.java` 的 `register(AgentProfile)` 中接入 `SkillConsistencyChecker`（避免 `register(Path)` 路径重复告警）
- [X] T012 [US3] 运行 `mvn -pl oryxos-core test -Dtest=SkillConsistencyTest,ProfileRegistryRuntimeTest` 验证 US3 全部通过

**Checkpoint**: User Story 3 独立可测且通过。

---

## Phase 5: User Story 4 - `daily-greeting` 示例目录、测试分组同步与课件修订建议 (Priority: P2)

**Goal**: 交付 `examples/agents/daily-greeting/` 声明式示例目录、在 `SkillConsistencyTest` 中加入示例加载校验、同步 `tools/dev/test-groups.json`，并编写第 29 节课件修订建议 `lesson-29-revision.md`。

**Independent Test**: 示例目录通过 `AgentDefinitionReader` 与 `SkillConsistencyChecker` 零告警加载；`tools/dev/test-groups.json` 登记与实测一致；全量 `mvn clean verify` 绿。

- [X] T013 [P] [US4] 新增声明式示例 Agent 定义 `examples/agents/daily-greeting/AGENT.md`（`schema_version: 1`、仅授权 `tools: [notify]`、`${TEAM_WEBHOOK_URL}` 环境变量占位、晨间定时 `0 0 9 * * *` `Asia/Shanghai` `enabled: false`、`max_iterations: 5`）与子指令 `examples/agents/daily-greeting/skills/greeting-style.md`（含 `required_tools: [notify]`）
- [X] T014 [US4] 在 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/SkillConsistencyTest.java` 中补充对 `examples/agents/daily-greeting/AGENT.md` 的加载与零告警一致性回归用例
- [X] T015 [P] [US4] 更新 `tools/dev/test-groups.json`，将 `ProfileRegistryRuntimeTest`、`SkillConsistencyTest` 登记入 `us1-contract` 分组，将 `AgentSchedulerRegisterTest` 登记入 `us5-schedules` 分组
- [X] T016 [P] [US4] 编写第 29 节课件修订建议 `specs/015-plugin-agent-runtime/lesson-29-revision.md`，记录双文件模型 vs 单目录模型的全部保留偏差、真实代码定位、harness 映射与剩余人工验收项

---

## Phase 6: Polish & 节级 DoD 验收门禁

**Purpose**: 运行全量门禁、检查 H4 六条全局不变量并输出验收报告与变更总结。

- [X] T017 运行全量 `mvn clean verify`（含 Spotless/Checkstyle/P3C/SpotBugs/FindSecBugs/PMD 与前序 16~26 节全部回归测试），确认全绿
- [X] T018 执行节级六项证据 DoD 核查（存在性核对、H4 六条全局不变量自查、剩余人工项清单与三段式变更总结）

---

## Dependencies & Execution Order

- **Phase 1 (T001)** → 确认基线
- **Phase 2 (US1: T002~T005)**、**Phase 3 (US2: T006~T008)**、**Phase 4 (US3: T009~T012)** 均聚焦 `oryxos-core` 的独立关注点，建议按顺序落地以保持每次编译与单测清晰反馈（其中 US3 复用 US1 的 `AgentCatalog.register` 入口）
- **Phase 5 (US4: T013~T016)** 依赖 US3 完成（T014 验证示例零告警加载）
- **Phase 6 (T017~T018)** 依赖所有用户故事完成

## Implementation Strategy

- **MVP First**: Phase 2 (US1) 率先补齐 `AgentCatalog` 运行时注册与启动校验一致性回归。
- **Incremental Delivery**: 依次叠加 Phase 3 (US2 定时运行时注册与句柄表) → Phase 4 (US3 `required_tools` 缺失告警) → Phase 5 (US4 示例目录、测试分组与修订建议) → Phase 6 (全量 `mvn clean verify` 验收)。
