# Phase 0 Research: Web Service 动态管理 Agent

## Decision 1: 单目录存储与 `AgentStore` 抽象

- **Decision**: 在 `oryxos-core` 定义 `AgentStore` 接口与 `WorkspaceAgentStore` 实现，操作 `.oryxos/agents/<name>/AGENT.md`，删除时将整个目录移至 `.oryxos/archive/<name>-<timestamp>/`。
- **Rationale**: 延续第 29 节已确认的单目录自足模型（TechnicalSolution §11.1~11.3），避免复活已取消的双文件模型；同时将文件系统读写、回滚删除与归档收口在 `AgentStore` 接口中，使 `AgentLifecycleServiceTest` 可直接用 Mockito `InOrder` 精确钉死编排顺序与失败回滚。
- **Alternatives considered**: 拆成 `SkillStore` + `ProfileStore` 两个独立接口（被软门禁拒绝，与单目录模型冲突）。

## Decision 2: `AGENT.md` 序列化与启动加载器 100% 复用

- **Decision**: `AgentLifecycleService` 使用 SnakeYAML 生成标准 `schema_version: 1` 的 YAML frontmatter + Markdown 正文写入 `AGENT.md`，随后直接调用 `AgentCatalog.register(Path)`——后者内部复用 `AgentDefinitionReader.derive(...)` + `validateAttachedConstraints(...)` + `SkillConsistencyChecker`。
- **Rationale**: 保证“API 建的 Agent 和手工丢目录建的 Agent 走同一段解析与校验代码”，彻底消除两条路径的行为漂移。
- **Alternatives considered**: 先手动拼装 `AgentProfile` 再分别校验和写文件（容易出现写盘格式与内存对象不一致的漂移风险）。

## Decision 3: `ScheduleCoordinator.unregisterProfile` 的事务与审计语义

- **Decision**: 在 `ScheduleCoordinator` 上新增 `unregisterProfile(AgentProfile profile)`，在 `synchronized (registrations)` 锁内：先以排除该 Agent 后的 `ScheduleDefinition` 集合调用 `store.reconcile(...)`（使持久化表将其标记为 `configured_present = 0` 但完整保留历史 `schedule_events`），再关闭并移除 `registrations` 中的活动句柄，清理 `generations` 与 `definitions`。
- **Rationale**: 与 `registerProfile` 对称，既保证定时任务立即停摆、不泄漏句柄，又保证历史审计记录不断链。

## Decision 4: REST 字段兼容与严格 Jackson 配置

- **Decision**: `oryxos-boot` 启用了 `FAIL_ON_UNKNOWN_PROPERTIES` 的严格 Jackson 反序列化。为同时兼容第 30 节课件中的 snake_case 示例 JSON（`required_tools`、`skill_content`、`mcp_servers`、`notify_channels`、`default_target`、`schedules[].zone`）与管理台/camelCase 调用，`ContractDtos` 中的输入 record 显式标注 `@JsonAlias` 并在 `AgentLifecycleService` 中同时支持 `zone` 和 `timezone`（均未传时默认使用工作区 `RuntimeConfig.timezone()`）。
- **Rationale**: 课件里的 `curl -d @daily-greeting.json` 可直接原样发给 `POST /api/v1/agents` 跑通，无需调用方改字段名。

## Decision 5: `PublishedOpenApiTest` 兼容策略

- **Decision**: 保留 `specs/001-single-node-agent-runtime/contracts/http-api.json` 对原有 19 个核心端点的逐字校验不动，仅在 `PublishedOpenApiTest` 中更新新增 5 个 `/api/v1/agents` 端点后的期望操作数（`24`）及对应新增 schema 的断言。
- **Rationale**: 严格遵守反作弊规则——不删任何已有契约断言，仅同步新增端点后的预期契约数量。
