# Final Verification Evidence: 第 25 节定时任务模块边界对齐与验收 harness

- **Branch**: `013-lesson25-scheduler-boundary`（切自 `012-lesson24-sandbox-boundary` `56e2f5f`）
- **Date**: 2026-11-30
- **JDK**: `openjdk version "21.0.13" 2026-10-20 LTS`
- **Verify Run ID**: `8f25e806-2f82-4727-95e4-145f232c96ed`（`us5-schedules` 分组运行 ID：`bdf5f66f-571d-4de1-abc0-eb5827e1dddd`）

## 1. 全量门禁 `./tools/dev/mvnw -B -o clean verify` 结果

- **构建结果**: `BUILD SUCCESS`（总耗时 `10:43 min`，全 10 个模块绿）
- **格式与静态/安全门禁**:
  - Spotless: 0 格式违规
  - Checkstyle / P3C: 全模块 0 违规
  - PMD / SpotBugs / FindSecBugs: `Quality gate PASS: 444 baseline entries, 4042 report-only findings`
  - 质量基线缩减检查:
    - `./tools/dev/quality-baseline --check-shrink 012-lesson24-sandbox-boundary` → `Baseline did not grow against 012-lesson24-sandbox-boundary: 444 entries`
    - `./tools/dev/quality-baseline --check-shrink origin/main` → `Baseline did not grow against origin/main: 444 entries`
- **全量测试统计（337 唯一测试，423 必跑分组登记，0 失败 / 0 错误 / 0 跳过）**:
  - `oryxos-core`: 67（含新增 `AgentSchedulerTest` 6 项，耗时 0.129s）
  - `oryxos-provider`: 20
  - `oryxos-storage`: 30（含 `ScheduleStorageContractTest` 2 项）
  - `oryxos-memory`: 21
  - `oryxos-tool`: 64（含第 24 节 Sandbox 全部 10 项回归）
  - `oryxos-cli`: 10
  - `oryxos-boot`: 125（含新增 `SpringScheduleAdapterTest` 2 项 + `ScheduleIntegrationTest` 16 项）

## 2. 第 25 节验收 Harness 逐项对号

| 课件守点 | 测试类与方法 | 结果 |
| --- | --- | --- |
| 注册时 `CronTrigger` 带上配置的 cron 与显式时区 | `AgentSchedulerTest#registerAll_passesConfiguredCronAndExplicitTimezoneToTimer` | PASS |
| `CronTrigger` 显式时区实测（独立于宿主机 `TZ`） | `SpringScheduleAdapterTest#cronTrigger_usesExplicitTimezoneInsteadOfHostDefault` | PASS |
| 取消定时注册释放触发器与 `nextRunAt` | `SpringScheduleAdapterTest#closeRegistration_cancelsFutureAndClearsNextRunAt` | PASS |
| 锁被占时本次触发直接跳过、不排队（核心回归 1：覆盖 `busy`、跨线程 `ReentrantLock`、跨任务隔离） | `AgentSchedulerTest#previousRunStillActive_skipsCurrentTriggerWithoutQueuing` | PASS |
| 任务抛异常不外抛、输出脱敏错误日志、锁在 `finally` 释放且二进宫可再进（核心回归 2） | `AgentSchedulerTest#taskThrowsException_doesNotPropagateAndReleasesLock` | PASS |
| 记录持久化失败向上传播且释放任务锁 | `AgentSchedulerTest#recordingFailure_propagatesAndStillReleasesLock` | PASS |
| 会话身份三元组固定进入统一 `AgentService` 入口 | `AgentSchedulerTest#scheduledTrigger_usesFixedSchedulerIdentityAndUnifiedAgentServiceIngress` | PASS |
| 空定时配置启动零注册 | `AgentSchedulerTest#emptySchedules_initializesCleanlyWithZeroRegistrations` | PASS |

- `us5-schedules` 分组门禁：`Test evidence PASS: 26 required cases; run bdf5f66f-571d-4de1-abc0-eb5827e1dddd`（26/26 全绿，零偏差）。

## 3. 本节交付物存在性核对

- `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java`（存在，已补齐脱敏 `LOG.error(...)`）
- `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleDefinition.java`（存在）
- `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentProfile.java`（存在，含 `schedules` 字段）
- `oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapter.java`（存在）
- `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/AgentSchedulerTest.java`（存在，非空，6 项全绿）
- `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapterTest.java`（存在，非空，2 项全绿）
- `specs/013-scheduler-boundary-refactor/lesson-25-revision.md`（存在，完整记录保留偏差与映射）

## 4. 前序第 16~24 节跨节回归证据

全量 `clean verify` 一次通过全部 337 个唯一测试（覆盖第 16 节 Provider、第 17 节 ReAct、第 18 节 CLI/Session、第 19 节 Notify、第 20 节 Tool/MCP、第 22 节 Memory、第 24 节 Sandbox 及既有 US5 契约），0 回归、0 跳过。

## 5. H4 六条全局不变量逐条自查

1. **涉外 IO 首行过 `Sandbox.enforce`**：通过。本节不新增涉外 IO；全部涉外内置工具已于第 24 节统一接线 `Sandbox.enforce(...)` 并通过本次 64 项 `oryxos-tool` 回归。
2. **LLM 调用成败落 `llm_calls`、工具执行成败落 `tool_invocations`**：通过。定时触发复用同一 `AgentService` 入口，审计链路零分支、零改动；调度失败同时落 `ScheduleEvent` 与脱敏 `ERROR` 日志。
3. **无明文密钥**：通过。`grep -rnE "(sk-[A-Za-z0-9]{16,}|ghp_[A-Za-z0-9]{20,}|AKIA[0-9A-Z]{16})" oryxos-core/src/ oryxos-boot/src/` 返回 `CLEAN`；`ScheduleCoordinator` 新增日志实测不泄露 `SECRET_CANARY_TOKEN`。
4. **`session_id` 仅在 `SessionManager` 内生成**：通过。全仓生产代码 `new Session(` 仅在 `SessionManager`（新建）与持久化反序列化/状态转换处出现，定时任务绝不自行拼装 `session_id`。
5. **无 Reactor / `CompletableFuture` / 新增自建线程池**：通过。本节生产改动（`ScheduleCoordinator.java`）仅增加 SLF4J 脱敏错误日志，`git diff` 检查返回 `CLEAN`；`oryxos-core/src/main` 零 Spring 导入。
6. **无 Spring AI 自动工具执行路径**：通过。`ProviderArchitectureGuardTest` 与全仓测试全部通过。

## 6. 剩余人工确认项（对应课件“五、做完怎么验”）

1. **真实到点触发一次**：在测试工作区 `AGENT.md` 将 `schedules` 设为每分钟，启动 `oryxos serve` 真实等待整分触发，核查 SQLite 中 `scheduled_tasks`、`task_executions`、`llm_calls`、`tool_invocations` 账目齐全。
2. **免编译改配置重启生效**：修改 `AGENT.md` 中 `schedules[].cron` 后直接重启服务，确认不经重新编译即按新 cron 触发。
3. **端到端预演**：用真实 Provider 走通“到点触发 → ReAct 循环 → 工具调用/通知 → 落审计表”，为第 31 节两个定时 Demo 踩实底座。
