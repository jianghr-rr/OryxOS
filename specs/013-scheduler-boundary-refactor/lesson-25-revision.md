# 第 25 节课件修订建议与边界对齐映射（定时任务模块）

- **对应规格**: `specs/013-scheduler-boundary-refactor/spec.md`
- **对应课件**: `docs/第25节：定时任务模块 原理解析、实现与代码讲解.md`
- **对应技术方案**: `docs/TechnicalSolution.md` §8.5、§10
- **分支**: `013-lesson25-scheduler-boundary`

## 1. 保留的偏差与已确认决策

| # | 课件原写法 | 现行生产实现 | 真实代码定位 | 依据 |
| --- | --- | --- | --- | --- |
| 1 | `oryxos-core` 新增 `AgentScheduler`（`@Component` + `@PostConstruct registerAll()` + `runOnce()` + `lockFor()`，直接依赖 Spring `ThreadPoolTaskScheduler` 与 `CronTrigger`）及 `ScheduleConfig` | 调度核心类为 `ScheduleCoordinator`（含 `initialize()`、`scheduled()`、`manual()`、按任务 ID 的 `admission` `ReentrantLock` 与 `busy` 在途集合、失败隔离与脱敏 `LOG.error(...)`）；配置快照为 `AgentProfile.Schedule` + `ScheduleDefinition`；`oryxos-core` 通过 `ScheduleTimer` 端口保持**零 Spring 编译依赖**，Spring `ThreadPoolTaskScheduler` + `CronTrigger` 适配位于 `oryxos-boot` 的 `SpringScheduleAdapter` + `ScheduleConfiguration` | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/{ScheduleCoordinator,ScheduleDefinition,ScheduleTimer}.java`、`oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/{AgentProfile,AgentDefinitionReader,CronSyntax}.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapter.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/ScheduleConfiguration.java` | 宪章 III（依赖通过契约连接）与维护者开工软门禁确认 A1（沿用 008/010/011 边界对齐模式，零新增公开重复类型、零 Spring 进 `oryxos-core`） |
| 2 | 会话身份三元组固定 `("scheduler", "scheduler", profileName)`，同一个 Profile 的历次定时触发复用同一个 Session（历史靠 `max_history_turns` 截断） | 自动定时触发固定使用渠道 `"scheduler"` 与系统用户 `ScheduleCoordinator.SYSTEM_USER`（`"oryxos-scheduler"`）配目标 Agent 名；`AgentService` 强制每次定时触发创建独立一次性会话（`Session.Kind.ONE_SHOT`，执行结算后自动 `ARCHIVED`），拒绝复用已有 `sessionId` | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java`、`oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentService.java`、`oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/ScheduleIntegrationTest.java` | spec 001 US5 生产契约与维护者软门禁确认 A2；避免长周期定时任务历史互相污染，同时保持全部既有 `us5-schedules` 契约测试零破坏 |
| 3 | 每条 `schedules` 可独立指定任意 `zone` | `ScheduleDefinition` 显式携带 `ZoneId` 并传给 `new CronTrigger(cron, timezone)`（实测不受宿主机 `TZ` 影响），缺省继承工作区 `runtime.timezone`；但启动校验要求单条 schedule 的 `timezone` 与工作区统一时区一致，不匹配时仅隔离该 Agent | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentDefinitionReader.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapter.java` | spec 001 US5 生产契约与维护者软门禁确认 A3 |
| 4 | 定时任务状态持久化与管理端点留到第 28 节补齐 | 仓库在 spec 001 中已提前包含 `ScheduleStore` / `JpaScheduleStore`（`scheduled_tasks` + `task_executions`）与 `ScheduleController`（`/api/v1/schedules` 四个运行控制端点），`RECORDING_FAILURE` 向上传播以守住宪章 V 审计底线 | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleStore.java`、`oryxos-storage/src/main/java/io/github/oryxlabs/oryxos/storage/schedule/JpaScheduleStore.java`、`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/ScheduleController.java` | spec 001 既有基线；本节不回退既有能力 |
| 5 | 课件示例测试 `上一次还没跑完_本次触发直接跳过` 在同一测试线程调用 `lock.lock()` 后直接调用 `runOnce`，且使用中文方法名与 Mockito | Java `ReentrantLock` 同线程可重入，若单线程加锁后同线程 `tryLock()` 会返回 `true` 而误判！现行 `AgentSchedulerTest` 同时用（1）在途执行 `busy` 门栓与（2）跨线程准入 `ReentrantLock` 竞争实测防重叠，并附加不同任务 ID 互不阻塞断言；全部测试方法名使用英文并由 `@DisplayName` 保留课件中文原文 | `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/AgentSchedulerTest.java` | 修复课件伪码的 `ReentrantLock` 同线程可重入陷阱 + `oryxos-lesson-dev` 英文方法名规范 |

## 2. 验收 Harness 测试映射（全数归入 `us5-schedules` 分组，共 26 项）

| 课件验收点 | 实际测试类与英文方法名 | `@DisplayName` |
| --- | --- | --- |
| 注册时 `CronTrigger` 带上了配置的 cron 和时区（调度编排层） | `AgentSchedulerTest#registerAll_passesConfiguredCronAndExplicitTimezoneToTimer` | 注册时CronTrigger带上了配置的cron和显式时区 |
| 注册时 `CronTrigger` 带上了配置的 cron 和时区（Spring 适配层实测） | `SpringScheduleAdapterTest#cronTrigger_usesExplicitTimezoneInsteadOfHostDefault` | CronTrigger按显式配置时区计算触发时刻而非宿主默认时区 |
| 取消定时注册释放触发器 | `SpringScheduleAdapterTest#closeRegistration_cancelsFutureAndClearsNextRunAt` | 取消定时注册后停止调度并清空下一次触发时间 |
| 锁被占时本次触发直接跳过、不排队（核心回归 1） | `AgentSchedulerTest#previousRunStillActive_skipsCurrentTriggerWithoutQueuing` | 上一次还没跑完_本次触发直接跳过 |
| `runOnce` 内部抛异常：不外抛、记脱敏错误日志、锁在 `finally` 释放（核心回归 2） | `AgentSchedulerTest#taskThrowsException_doesNotPropagateAndReleasesLock` | 任务抛异常_不外抛且锁必须被释放 |
| 边界：记录持久化失败向上传播且锁必释放 | `AgentSchedulerTest#recordingFailure_propagatesAndStillReleasesLock` | 记录持久化失败_向上抛出以暂停闸门且释放任务锁 |
| 会话身份三元组固定进入统一 `AgentService` 入口 | `AgentSchedulerTest#scheduledTrigger_usesFixedSchedulerIdentityAndUnifiedAgentServiceIngress` | 会话身份三元组固定进入统一AgentService入口 |
| 边界：空定时配置启动零注册 | `AgentSchedulerTest#emptySchedules_initializesCleanlyWithZeroRegistrations` | 空定时配置_启动注册零任务且不报错 |
| 端到端集成与跨 JVM 恢复（既有生产套件） | `ScheduleIntegrationTest`（16 项）+ `ScheduleStorageContractTest`（2 项） | 覆盖真实 Spring cron、`serve`/`gateway` 独立进程、`chat` 不启用自动调度、跨重启无补跑与故障隔离 |

## 3. 剩余人工确认项（对应课件“五、做完怎么验”）

1. **真实到点触发一次**：在私有测试工作区的 `AGENT.md` 中将 `schedules` 设为每分钟（如 `0 * * * * *`），以 `oryxos serve` 启动并真实等待一次整分触发，核查 SQLite 中 `scheduled_tasks`、`task_executions`、`llm_calls`、`tool_invocations` 均有完整记录。
2. **免编译改配置重启生效**：修改 `AGENT.md` 中的 cron 表达式后直接重启服务（不重新编译），体感确认按新时间触发。
3. **端到端预演**：使用真实 Provider 完整走通“到点自动触发 → ReAct 循环 → 工具调用/通知 → 落审计表”，为第 31 节每日天气与每日科技日报两个定时 Demo 踩实底座。
