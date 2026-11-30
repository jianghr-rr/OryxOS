# Research & Technical Decisions: 定时任务模块边界对齐与验收 harness（第 25 节）

**Date**: 2026-11-30 | **Feature**: `013-scheduler-boundary-refactor` | **Branch**: `013-lesson25-scheduler-boundary`

## 1. 本地依赖核查（H3 写前核验）

已执行 `./tools/dev/mvnw -B -o -pl oryxos-core,oryxos-boot dependency:tree`（使用锁定 JDK 21.0.13）：
- `oryxos-core`（compile）：`org.slf4j:slf4j-api:2.0.18`、`org.yaml:snakeyaml`（无 Spring 依赖）。
- `oryxos-core`（test）：`org.springframework.boot:spring-boot-starter-test:3.5.16`（包含 `junit-jupiter`、`logback-classic`、`mockito-core:5.17.0`、`spring-context:6.2.19`）。
- `oryxos-boot`（compile）：`org.springframework:spring-context:6.2.19`（包含 `org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler`、`org.springframework.scheduling.support.CronTrigger`、`org.springframework.scheduling.support.SimpleTriggerContext`）。
- 结论：所需全部运行时与测试依赖均已存在于锁定 BOM 中，**零新增第三方依赖**。

## 2. 既有生产调度架构审计

1. **核心层（`oryxos-core`）**：
   - `AgentProfile.Schedule(id, cron, timezone, message, enabled, maxDurationSeconds)`：由 `AgentDefinitionReader.derive(...)` 从 `AGENT.md` frontmatter `schedules` 解析，使用 `CronSyntax.validate(cron)` 做无 Spring 依赖的 6 位 cron 校验，并校验 `timezone` 合法且匹配工作区 `runtime.timezone`。
   - `ScheduleDefinition`：启动期不可变文件快照，全局 ID 格式 `<agentName>:<localId>`，含 SHA-256 `definitionHash()`，`toString()` 仅输出 `id` 不泄露 `message`。
   - `ScheduleTimer`：隔离 Spring 调度器的核心端口（`Registration register(ScheduleDefinition, Consumer<Instant>)`）。
   - `ScheduleCoordinator`：维护 `admission`（按任务 ID 的 `ReentrantLock`）与 `busy`（在途任务 ID 集合），提供 `initialize()`、`scheduled()`、`manual()`、`setEnabled()`、`list()`、`history()`、`close()`。
2. **适配层（`oryxos-boot`）**：
   - `SpringScheduleAdapter`：内部持有 `ThreadPoolTaskScheduler`（`poolSize=2`、线程前缀 `oryx-schedule-`、关闭后不补跑），在 `register(...)` 与 `next(...)` 中使用 `new CronTrigger(definition.cron(), definition.timezone())`。
   - `ScheduleConfiguration`：扫描可用 Agent 派生 `ScheduleDefinition`，根据 `oryxos.scheduling.enabled` 开关启用自动定时注册（`serve`/`gateway` 开启，`chat` 关闭）。
3. **存储与接口层（`oryxos-storage` / `oryxos-web`）**：
   - `JpaScheduleStore` 持久化 `scheduled_tasks` 与 `task_executions`，`ScheduleController` 暴露 `/api/v1/schedules` 四个运行控制端点（已提前覆盖第 28 节能力）。

## 3. 关键技术决策与隐患分析

### 决策 1：防重叠测试中 `ReentrantLock` 的可重入陷阱
- **发现**：课件示例测试 `上一次还没跑完_本次触发直接跳过` 在同一测试线程调用 `lock.lock()` 后立即调用 `runOnce`。由于 Java `ReentrantLock` 对同一持有线程是可重入的，同一线程再次调用 `lock.tryLock()` 会返回 `true` 而不会跳过！
- **方案**：在 `ScheduleCoordinator` 中防重叠由两道真实屏障共同保障：
  1. `admission`（按任务 ID 的 `ReentrantLock`）：保护准入临界区，跨线程竞争时 `tryLock()` 立即返回 `false` 并记 `SKIPPED_OVERLAP`；
  2. `busy`（`ConcurrentHashMap.newKeySet()`）：跨整次异步/同步执行周期，在任务执行结束回调 `() -> busy.remove(id)` 前，**无论同线程还是跨线程**再次触发都会立即返回 `SKIPPED_OVERLAP` 且不调用 `AgentService`。
- **测试设计**：在 `AgentSchedulerTest.previousRunStillActive_skipsCurrentTriggerWithoutQueuing` 中同时验证：
  - 任务 1 执行中停在同步门栓（`busy` 占用）时，主线程再次触发立即返回 `SKIPPED_OVERLAP` 且 `AgentService` 仅被调用 1 次；
  - 任务 1 在子线程进入 `store.find` 持住 `admission` `ReentrantLock` 时，另一线程触发立即非阻塞返回 `SKIPPED_OVERLAP`；
  - 与此同时不同任务 ID（`other:daily`）可正常触发执行，证明锁粒度精确到单个任务 ID。
- **收益**：无需向 `ScheduleCoordinator` 暴露内部可变 `Lock` 引用（避免 SpotBugs `EI_EXPOSE_REP` 告警），且真实测试了两道防重叠屏障。

### 决策 2：调度异常分支的脱敏日志设计
- **发现**：`ScheduleCoordinator.admit(...)` 第 281~293 行捕获 `RuntimeException` 后，对非 `RECORDING_FAILURE` 异常仅释放 `busy` 并写入 `ScheduleEvent(FAILED, code)`，没有调用 SLF4J `LOG.error(...)`。
- **方案**：为 `ScheduleCoordinator` 增加 `private static final Logger LOG = LoggerFactory.getLogger(ScheduleCoordinator.class);`：
  - 普通异常分支：`LOG.error("Scheduled task {} failed with code={} exception={}", id, code, error.getClass().getSimpleName());`
  - `RECORDING_FAILURE` 分支：`LOG.error("Scheduled task {} failed with code=RECORDING_FAILURE", id);` 后继续 `throw error;`
- **安全边界**：绝不将 `error.getMessage()`、堆栈原文或 `definition.message()` 直接输出到日志，防止凭据或业务敏感正文外泄（满足宪章 IV 与 H4 全局不变量）。
- **测试验证**：在 `AgentSchedulerTest` 中通过 Logback `ListAppender<ILoggingEvent>` 挂载到 `ScheduleCoordinator` 对应 logger，故意抛出带 `"SECRET_CANARY_TOKEN"` 的异常，断言：
  1. 输出了 `Level.ERROR` 日志；
  2. 日志包含 `scheduleId` 与 `EXECUTION_FAILED`；
  3. 日志不含 `"SECRET_CANARY_TOKEN"`。

### 决策 3：定时触发异常后“二进宫”锁释放测试方式
- **方案**：在 `AgentSchedulerTest.taskThrowsException_doesNotPropagateAndReleasesLock` 中，使用可变 `Supplier<AgentService>`（或受控行为）在第一次触发时抛出 `RuntimeException("boom SECRET_CANARY_TOKEN")`，断言 `assertDoesNotThrow`、返回 `FAILED` 事件、写出脱敏错误日志；随后立即在第二次触发时返回正常 `AgentService`，断言第二次成功执行且 `AgentService` 分发计数恰好为 2，直接等价覆盖课件第二个核心回归测试的“二进宫”防死锁守点。

### 决策 4：定时适配器显式时区回归（不依赖宿主 `TZ`）
- **方案**：在 `SpringScheduleAdapterTest` 中使用 `Clock.fixed(Instant.parse("2026-11-13T16:00:01Z"), ZoneOffset.UTC)`：
  - 对 `cron = "0 0 9 * * *"` + `ZoneId.of("Asia/Shanghai")`（UTC+8），断言下一次触发时刻为 `2026-11-14T01:00:00Z`；
  - 对同一 `cron = "0 0 9 * * *"` + `ZoneId.of("America/New_York")`（UTC-5），断言下一次触发时刻为 `2026-11-14T14:00:00Z`；
  - 验证 `register(...)` 返回的 `Registration.nextRunAt()` 与之一致，且 `close()` 后 `nextRunAt()` 变为 `null`。
  - 全程无需修改全局 `TimeZone.setDefault`，无并发测试副作用，毫秒级执行。
