# Data Model & Harness Mapping: 定时任务模块边界对齐（第 25 节）

**Feature**: `013-scheduler-boundary-refactor` | **Date**: 2026-11-30

## 1. 核心契约与实体（均保留既有生产契约，无新增表或公开类型）

### 1.1 `AgentProfile.Schedule`（`oryxos-core`）
- **字段**：`id: String`、`cron: String`（6 位 Spring cron）、`timezone: ZoneId`（显式时区，须匹配工作区 `runtime.timezone`）、`message: String`（触发时喂给 Agent 的任务指令）、`enabled: boolean`、`maxDurationSeconds: int`（≥ 60）。
- **安全约束**：`toString()` 固定返回 `"Schedule[task withheld]"`，不泄露 `message`。

### 1.2 `ScheduleDefinition`（`oryxos-core`）
- **字段**：`id: String`（`<agentName>:<localId>`）、`agentName: String`、`localId: String`、`cron: String`、`timezone: ZoneId`、`message: String`、`initiallyEnabled: boolean`、`maxDurationSeconds: int`。
- **衍生方法**：`definitionHash()`（SHA-256 摘要，不含持久化状态）。
- **安全约束**：`toString()` 仅返回 `"ScheduleDefinition[id=" + id + "]"`。

### 1.3 `ScheduleCoordinator`（`oryxos-core`，生产核心）
- **常量**：`SYSTEM_USER = "oryxos-scheduler"`。
- **并发与隔离状态**：
  - `admission: Map<String, ReentrantLock>`（按任务 ID 准入锁，`tryLock()` 失败立即跳过，持有后必在 `finally` 释放）；
  - `busy: Set<String>`（按任务 ID 在途标记，执行结束清理回调移除，异常捕获分支立即移除）；
  - `registrations: Map<String, ScheduleTimer.Registration>` + `generations: Map<String, Object>`（停用/重启用代际防旧回调串扰）。
- **本次最小改动**：补充 SLF4J `LOG` 字段，在 `admit(...)` 捕获 `RuntimeException` 时输出脱敏 `LOG.error(...)`。

### 1.4 触发状态流转（`ScheduleEvent.Status`）

| 场景 | 条件 | 事件状态 | 异常行为 | 锁与 `busy` 状态 |
| --- | --- | --- | --- | --- |
| 正常派发 | `enabled && READY && !busy` | `DISPATCHED` | 正常返回 `Attempt` | `admission` 释放；`busy` 执行结束后释放 |
| 重叠跳过（准入锁/在途） | `!lock.tryLock()` 或 `!busy.add(id)` | `SKIPPED_OVERLAP` (`SCHEDULE_BUSY`) | 不外抛、不调 `AgentService` | 不影响已有执行占用 |
| 运行闸门暂停 | `gate.state() != READY` | `SKIPPED_PAUSED` (`EXECUTION_PAUSED`) | 不外抛、不调 `AgentService` | `admission` 在 `finally` 释放 |
| 普通执行/派发异常 | 非 `RECORDING_FAILURE` 的 `RuntimeException` | `FAILED`（或 `SKIPPED_PAUSED`） | **记脱敏 `LOG.error`、不外抛** | `busy` 立即移除、`admission` 在 `finally` 释放 |
| 记录持久化异常 | `OryxError("RECORDING_FAILURE")` | — | 记脱敏 `LOG.error` 并向上传播 | `busy` 立即移除、`admission` 在 `finally` 释放 |

## 2. 课件验收 harness ↔ 代码测试精确映射

| 课件第 25 节验收守点 | 测试类 | 测试方法名（英文） | `@DisplayName`（课件原文） |
| --- | --- | --- | --- |
| 注册时 `CronTrigger` 带上了配置的 cron 和时区 | `AgentSchedulerTest`（`oryxos-core`） | `registerAll_passesConfiguredCronAndExplicitTimezoneToTimer` | `注册时CronTrigger带上了配置的cron和显式时区` |
| 注册时 `CronTrigger` 带上了配置的 cron 和时区（适配层实测） | `SpringScheduleAdapterTest`（`oryxos-boot`） | `cronTrigger_usesExplicitTimezoneInsteadOfHostDefault` | `CronTrigger按显式配置时区计算触发时刻而非宿主默认时区` |
| 定时注册取消后停止计算下一次触发 | `SpringScheduleAdapterTest`（`oryxos-boot`） | `closeRegistration_cancelsFutureAndClearsNextRunAt` | `取消定时注册后停止调度并清空下一次触发时间` |
| 锁被占时本次触发直接跳过、不排队（核心回归 1） | `AgentSchedulerTest`（`oryxos-core`） | `previousRunStillActive_skipsCurrentTriggerWithoutQueuing` | `上一次还没跑完_本次触发直接跳过` |
| `runOnce` 内部抛异常：不外抛、记脱敏错误日志、锁在 `finally` 释放（核心回归 2） | `AgentSchedulerTest`（`oryxos-core`） | `taskThrowsException_doesNotPropagateAndReleasesLock` | `任务抛异常_不外抛且锁必须被释放` |
| 记录失败边界：向上传播以守住审计底线且释放锁 | `AgentSchedulerTest`（`oryxos-core`） | `recordingFailure_propagatesAndStillReleasesLock` | `记录持久化失败_向上抛出以暂停闸门且释放任务锁` |
| 会话身份固定进入统一 `AgentService` 入口 | `AgentSchedulerTest`（`oryxos-core`） | `scheduledTrigger_usesFixedSchedulerIdentityAndUnifiedAgentServiceIngress` | `会话身份三元组固定进入统一AgentService入口` |
| 边界：空定时配置启动零注册 | `AgentSchedulerTest`（`oryxos-core`） | `emptySchedules_initializesCleanlyWithZeroRegistrations` | `空定时配置_启动注册零任务且不报错` |

## 3. `us5-schedules` 测试分组计数变化

- 变更前：18 项（`ScheduleIntegrationTest` 16 项 + `ScheduleStorageContractTest` 2 项）。
- 本次新增：8 项（`AgentSchedulerTest` 6 项 + `SpringScheduleAdapterTest` 2 项）。
- 变更后：26 项。
