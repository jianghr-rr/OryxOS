# Internal Contracts: 运行时注册与 Skill 工具一致性

## 1. `AgentCatalog` 运行时注册契约

```java
// 从磁盘 AGENT.md 派生并注册（与启动 load() 走同一 AgentDefinitionReader.derive + 校验链）
public AgentProfile register(Path agentDefinitionFile);

// 直接校验并注册内存 AgentProfile（复用同一 provider / tools / mcp_servers / cron 校验逻辑）
public void register(AgentProfile profile);
```

### 不变量
1. 校验失败时抛出 `OryxError`，其 `code()` 与 `getMessage()` 与启动加载路径（`AgentDefinitionReader.derive` / `AgentCatalog.validateTools` / `AgentCatalog.validateSchedules`）**完全一致**。
2. 校验失败时，原 `AgentCatalog` 中已有条目保持不变。
3. 校验成功后，`require(profile.name())` 立即返回新注册的 `AgentProfile`。

## 2. `ScheduleCoordinator` 单 Agent 运行时注册契约

```java
// 为单个 Agent 注册其声明的所有定时任务，并留存活动句柄
public void registerProfile(AgentProfile profile);

// 包内只读视图（用于单元测试验证句柄表状态）
Map<String, ScheduleTimer.Registration> scheduledTasks();
```

### 不变量
1. 与 `initialize()` 共享 `store.reconcile(...)` 与 `refreshTimers()` 逻辑。
2. 启用任务在 `automatic == true` 时必定通过 `ScheduleTimer.register(definition, trigger)` 登记，传入的 `ScheduleDefinition` 携带与 `AgentProfile.Schedule` 一致的 `cron` 和 `ZoneId`，且返回的句柄保存在 `registrations`（`scheduledTasks()` 可见）。
3. 禁用任务（`enabled == false`）不登记活动定时器句柄。
4. 重复对同一 Agent 调用 `registerProfile` 时，旧的变更/移除任务句柄必须被关闭，不泄漏。

## 3. `required_tools` 一致性告警契约

- 触发点：`AgentDefinitionReader.derive(...)` 与 `AgentCatalog.register(AgentProfile)`。
- 校验规则：`missing = required_tools \ profile.tools()`。
- 告警格式：SLF4J `WARN` 日志，包含 Agent 名称、Skill 来源（`AGENT.md` 或 `skills/<file>.md`）及缺失的工具名称列表。
- 权限边界：仅告警，绝不向 `profile.tools()` 自动追加缺失工具，不阻断合法 Agent 注册。
