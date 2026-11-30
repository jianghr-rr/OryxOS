# Implementation Plan: 定时任务模块边界对齐与验收 harness（对齐第 25 节课件与技术方案）

**Branch**: `013-lesson25-scheduler-boundary` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/013-scheduler-boundary-refactor/spec.md`

## Summary

第 25 节的定时任务模块主体已在 `spec 001` 以生产级形态落地：核心调度逻辑位于 `oryxos-core` 的 `ScheduleCoordinator` / `ScheduleDefinition` / `ScheduleTimer` / `AgentProfile.Schedule` / `CronSyntax`，Spring `ThreadPoolTaskScheduler` + `CronTrigger` 适配位于 `oryxos-boot` 的 `SpringScheduleAdapter` / `ScheduleConfiguration`，持久化位于 `oryxos-storage` 的 `JpaScheduleStore`，控制端点位于 `oryxos-web` 的 `ScheduleController`。但存在两处缺口：
1. `oryxos-core` 尚无课件验收 harness 命名的独立单测类 `AgentSchedulerTest`（现行测试均位于 `oryxos-boot` 与 `oryxos-storage`）；
2. `ScheduleCoordinator` 在 `admit(...)` 捕获非记录类调度异常时仅写入 `ScheduleEvent(FAILED)`，缺少显式脱敏 `LOG.error(...)` 日志（未满足课件坑三“失败不能悄悄没声音”的可观测性要求）。

沿用 008/010/011 边界对齐模式与本次开工软门禁已确认的四项决策，本次以**保持生产契约零破坏、核心模块零 Spring 依赖、零新增第三方依赖**的方式完成四件事：

1. **补齐调度失败脱敏错误日志（最小生产改动）**：
   - 在 `oryxos-core` 的 `ScheduleCoordinator` 增加 SLF4J `Logger`，于 `admit(...)` 的 `catch (RuntimeException error)` 分支输出脱敏错误日志（仅包含 `scheduleId`、分类错误码与异常类名，绝不打印任务消息正文或原始异常中的潜在敏感串），同时保持 `RECORDING_FAILURE` 向上传播与 `finally` 释放锁语义不变。
2. **落地核心模块验收 harness `AgentSchedulerTest`**：
   - 在 `oryxos-core` 新增 `io.github.oryxlabs.oryxos.core.schedule.AgentSchedulerTest`（`@Tag("us5-schedules")`），离线无 Spring 容器、无真实时钟等待，原样落地课件四个守点与两个核心回归测试（英文方法名 + `@DisplayName` 保留课件中文原文）：
     - 启动注册仅向 `ScheduleTimer` 传递已启用任务的 cron 与显式 `ZoneId`；
     - 上一次任务尚未结束（覆盖在途执行 `busy` 与跨线程准入 `ReentrantLock` 占用）时直接跳过不排队、不调用 `AgentService`，且不同任务 ID 互不阻塞；
     - 任务派发抛异常时不外抛、写出脱敏 `ERROR` 日志且锁与忙碌标记可靠释放，二次触发（二进宫）成功再次进入 `AgentService`；
     - `RECORDING_FAILURE` 按宪章 V 向上传播且依然释放锁与忙碌标记；
     - 定时触发固定携带 `("scheduler", ScheduleCoordinator.SYSTEM_USER, agentName)` 进入与 CLI/Web 统一的 `AgentService` 入口；
     - 空定时配置启动初始化正常完成且零注册。
3. **补齐定时适配器显式时区单测 `SpringScheduleAdapterTest`**：
   - 在 `oryxos-boot` 新增 `io.github.oryxlabs.oryxos.boot.schedule.SpringScheduleAdapterTest`（`@Tag("us5-schedules")`），离线确定性验证 `SpringScheduleAdapter` 将 `ScheduleDefinition` 的 `cron` 与显式 `ZoneId` 绑定给 `CronTrigger`（独立于宿主机 `TimeZone`）以及取消注册释放 `nextRunAt()`。
4. **测试分组同步与第 25 节课件修订建议**：
   - 将新增测试类与方法登记入 `tools/dev/test-groups.json` 的 `us5-schedules` 分组，同步更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`。
   - 交付 `specs/013-scheduler-boundary-refactor/lesson-25-revision.md`，完整记录三项已确认保留偏差、真实代码定位、测试映射与剩余人工验收项。

技术决定见 [research.md](./research.md)，实体与测试映射见 [data-model.md](./data-model.md)，验证步骤见 [quickstart.md](./quickstart.md)。

## Technical Context

**Language/Version**: JDK 21 + Spring Boot 3.x（3.5.16）+ Spring AI Alibaba（动手前已跑 `./tools/dev/mvnw -B -o -pl oryxos-core,oryxos-boot dependency:tree` 确认锁定 BOM 里目标依赖存在）、SQLite + Spring Data JPA。凭证走环境变量占位，不落明文。SQLite 用手工建表脚本，不依赖 `hibernate.ddl-auto=update`（本节无表结构变更）。

**Primary Dependencies**:
- `oryxos-core`（compile）：`org.yaml:snakeyaml`、`org.slf4j:slf4j-api:2.0.18`（零 Spring 编译依赖）；（test）：`org.springframework.boot:spring-boot-starter-test:3.5.16`（含 JUnit 5、Logback `ListAppender`、Mockito 5.17.0）。
- `oryxos-boot`（compile）：`oryxos-core`、`org.springframework:spring-context:6.2.19`（提供 `ThreadPoolTaskScheduler`、`CronTrigger`、`SimpleTriggerContext`）。
- 零新增或升级任何第三方依赖。

**Module Placement（按第 25 节与 TechnicalSolution §10）**:
- 既有调度核心与配置快照：`ScheduleCoordinator`、`ScheduleDefinition`、`ScheduleTimer`、`ScheduleState`、`ScheduleEvent`、`AgentProfile.Schedule`、`CronSyntax` → `oryxos-core`（本次仅在 `ScheduleCoordinator` 补充脱敏 `LOG.error(...)`）
- 既有 Spring 调度适配：`SpringScheduleAdapter`、`ScheduleConfiguration` → `oryxos-boot`（保持不变）
- 新增核心验收 harness：`AgentSchedulerTest` → `oryxos-core`（包 `io.github.oryxlabs.oryxos.core.schedule`）
- 新增定时适配器时区单测：`SpringScheduleAdapterTest` → `oryxos-boot`（包 `io.github.oryxlabs.oryxos.boot.schedule`）

**Testing Strategy（按课件“验收 harness”）**:
- 测试策略按课件“验收 harness”执行：`AgentSchedulerTest` + `SpringScheduleAdapterTest`（覆盖注册 `CronTrigger` 携带 cron 与显式时区、锁被占直接跳过不排队、任务抛异常不外抛且在 `finally` 释放锁并二进宫可再进、脱敏错误日志、固定调度会话身份进入统一 `AgentService` 入口），联动既有 `ScheduleIntegrationTest`（16 项）与 `ScheduleStorageContractTest`（2 项）。
- 单测默认跑、集成冒烟打 `@Tag("integration")` CI 跳过；本节新增用例均为离线确定性单测，全部打 `@Tag("us5-schedules")` 并登记入 `tools/dev/test-groups.json`；实现完成的定义是 `./tools/dev/mvnw -B -ntp clean verify` 全绿。

**Constraints & Static Checks**:
- 避开 P3C/ASM 解析不了的 Java 18+ 语法形态（如增强 switch 的 `default ->` 写法），静态检查（Spotless + Checkstyle/P3C + SpotBugs + FindSecBugs + PMD + quality-baseline）是构建门禁。
- 全部测试方法名必须是英文，课件中文原文保留在 `@DisplayName` 中。
- 质量基线只减不增（对照前序基线与 `origin/main` 零新增告警）。
- 全局不变量 H4 守点：不引入 Reactor / `CompletableFuture` / 自建线程池（仅复用 `oryxos-boot` 既有 `ThreadPoolTaskScheduler` 适配器与测试内短生命周期线程/同步器），无明文密钥，`session_id` 仅由 `SessionManager` 内部生成。

## Constitution Check

| 原则 | 检查点 | 结论 |
| --- | --- | --- |
| I 单机内核优先 | 仅做单实例进程内防重叠锁，不做分布式协调/选主/分布式锁、不做自动重试与自动告警；复用既有 `AgentService` 链路 | 通过 |
| II ReAct 与工具执行统一掌控 | 定时任务仅作为触发源汇入 `AgentService`，不碰 `ReActLoop`、不引入 Spring AI 自动工具执行 | 通过 |
| III 职责分离与契约连接 | `oryxos-core` 通过 `ScheduleTimer` 端口隔离 Spring，保持零 Spring 编译依赖，无循环依赖 | 通过 |
| IV 工具操作受控与数据边界 | 新增失败日志仅输出 `scheduleId`、分类错误码与异常类名，绝不打印任务消息正文、凭据或原始敏感异常内容 | 通过 |
| V 分阶段审计与可恢复 | 复用 `AgentService` 既有 `llm_calls`/`tool_invocations` 与 `ScheduleStore` 事件审计；保留 `RECORDING_FAILURE` 向上传播语义，不改表结构 | 通过 |
| VI 可演示可检查 | 新增离线确定性 `AgentSchedulerTest`（6 项）与 `SpringScheduleAdapterTest`（2 项）纳入 `us5-schedules` 门禁，剩余真实每分钟 cron 等待列为人工项 | 通过 |
| VII 一致性 | 全部四项软门禁决策均已获维护者确认，保留偏差完整记录于 `spec.md` 与 `lesson-25-revision.md` | 通过 |

## Project Structure

### Documentation (this feature)

```text
specs/013-scheduler-boundary-refactor/
├── spec.md                         # 本功能规格（含四项已确认决策与保留偏差）
├── plan.md                         # 本文件
├── research.md                     # Phase 0 现状、依赖树、锁重入与日志脱敏核查
├── data-model.md                   # Phase 1 调度实体、状态转移与 harness 映射
├── quickstart.md                   # Phase 1 验证命令与人工验收清单
├── checklists/requirements.md      # 规格质量检查清单
├── evidence/                       # 实施阶段基线与最终验证证据
├── lesson-25-revision.md           # 第 25 节课件修订建议与测试映射（FR-008）
└── tasks.md                        # 任务拆解（固定停点前供用户确认）
```

### Source Code (repository root)

```text
oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/
└── ScheduleCoordinator.java                        # 改：补充 SLF4J Logger，在异常隔离分支输出脱敏 ERROR 日志

oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/
└── AgentSchedulerTest.java                         # 新：第 25 节验收 harness（6 项，@Tag("us5-schedules")）

oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/schedule/
└── SpringScheduleAdapterTest.java                  # 新：CronTrigger 显式时区与取消注册单测（2 项，@Tag("us5-schedules")）

tools/dev/test-groups.json                          # 改：us5-schedules 登记 AgentSchedulerTest（6 项）与 SpringScheduleAdapterTest（2 项）
tools/dev/README.md                                 # 改：同步 us5-schedules 分组说明与用例计数（18 → 26 项）
specs/001-single-node-agent-runtime/verification.md # 改：同步 us5-schedules 分组表与说明
```

**Structure Decision**: 保持现有九模块结构与全部公共契约零破坏；仅在 `oryxos-core` 的 `ScheduleCoordinator` 增加 4 行脱敏错误日志，新增两个离线单测类（`AgentSchedulerTest` 与 `SpringScheduleAdapterTest`）并同步测试分组与课件修订文档。

## 实施顺序与依赖

| 阶段 | 内容 | 依赖 | 退出条件 |
| --- | --- | --- | --- |
| S0 基线核查 | 记录 `oryxos-core`/`oryxos-boot` 离线依赖树、`us5-schedules` 现有基线（18 项）与分支切出信息 | — | `evidence/baseline-snapshot.md` |
| S1 核心验收 harness 与脱敏失败日志（测试先行） | 落地 `AgentSchedulerTest`（6 项）并在 `ScheduleCoordinator` 补充脱敏 `LOG.error(...)`，验证红→绿 | S0 | `oryxos-core` `AgentSchedulerTest` 全绿 |
| S2 定时适配器显式时区单测 | 落地 `SpringScheduleAdapterTest`（2 项）验证 `CronTrigger(cron, timezone)` 与取消注册 | S1 | `oryxos-boot` `SpringScheduleAdapterTest` 全绿 |
| S3 分组同步与第 25 节课件修订建议 | 更新 `test-groups.json`、`tools/dev/README.md`、`verification.md` 与 `lesson-25-revision.md` | S2 | `us5-schedules`（26 项）分组门禁零偏差全绿 |
| S4 全量门禁验收与 H4 复核 | 运行 `./tools/dev/mvnw -B -ntp clean verify`、`quality-baseline` 检查、前序 16~24 节全量回归与 H4 六条不变量核查 | S3 | 全绿，证据写入 `evidence/final-verification.md` |
