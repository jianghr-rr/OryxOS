---
description: "Task list for Lesson 25 scheduler boundary alignment and acceptance harness"
---

# Tasks: 定时任务模块边界对齐与验收 harness（第 25 节）

**Input**: Design documents from `/specs/013-scheduler-boundary-refactor/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `quickstart.md`

**Tests**: 本功能明确要求落地第 25 节验收 harness（`AgentSchedulerTest` 与 `SpringScheduleAdapterTest`），遵循测试先行（harness-first）原则，全部测试方法名使用英文并以 `@DisplayName` 保留课件中文原文。

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`)
- Include exact file paths in descriptions

## Phase 1: Setup（基线核查与快照）

**Purpose**: 固化依赖树、既有 `us5-schedules` 测试分组基线与四项软门禁确认结论

- [X] T001 记录 `oryxos-core` / `oryxos-boot` 离线依赖树、`us5-schedules` 现有 18 项基线及四项软门禁决策到 `specs/013-scheduler-boundary-refactor/evidence/baseline-snapshot.md`

---

## Phase 2: Foundational（前序依赖核验）

**Purpose**: 确认前序第 16~24 节交付物与既有调度核心契约编译/基线就位

- [X] T002 核验 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapter.java` 与 `oryxos-core` 零 Spring 编译依赖，运行现有 `us5-schedules` 分组确认基线全绿（18 项）

**Checkpoint**: 基线快照与现有 `us5-schedules`（18 项）均确认就位，进入用户故事实现。

---

## Phase 3: User Story 1 - 核心调度验收 harness（Priority: P1）🎯 MVP

**Goal**: 在 `oryxos-core` 落地课件命名的 `AgentSchedulerTest`（6 项，打 `@Tag("us5-schedules")`），离线确定性覆盖注册 cron+时区、防重叠跳过、异常隔离与锁释放（二进宫）及固定调度身份进入统一 `AgentService` 入口。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-core test -Dtest=AgentSchedulerTest`，6 项全部在离线毫秒级执行并通过（注：脱敏日志断言在 US2 补齐生产日志后由红转绿）。

### Tests for User Story 1（Harness 先行）⚠️

- [X] T003 [US1] 创建 `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/AgentSchedulerTest.java`（`@Tag("us5-schedules")`），落地课件 4 个守点与 2 个核心回归测试及边界用例（全部英文方法名 + `@DisplayName` 保留课件原文）：`registerAll_passesConfiguredCronAndExplicitTimezoneToTimer`、`previousRunStillActive_skipsCurrentTriggerWithoutQueuing`（同时覆盖在途 `busy`、跨线程 `ReentrantLock` 竞争及跨任务 ID 隔离）、`taskThrowsException_doesNotPropagateAndReleasesLock`（含二进宫调用计数为 2 与脱敏 ERROR 日志断言）、`recordingFailure_propagatesAndStillReleasesLock`、`scheduledTrigger_usesFixedSchedulerIdentityAndUnifiedAgentServiceIngress`、`emptySchedules_initializesCleanlyWithZeroRegistrations`

**Checkpoint**: `AgentSchedulerTest` 就位；此时脱敏错误日志断言呈预期红灯（证明测试真实捕捉缺失日志），进入 US2 补齐生产日志使其转绿。

---

## Phase 4: User Story 2 - 调度失败脱敏日志观测与定时适配器显式时区验证（Priority: P1）

**Goal**: 补齐 `ScheduleCoordinator` 异常分支的脱敏 `LOG.error(...)` 日志使 `AgentSchedulerTest` 全绿，并落地 `SpringScheduleAdapterTest`（2 项）验证 `CronTrigger(cron, timezone)` 显式时区与取消注册行为。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-core test -Dtest=AgentSchedulerTest` 与 `./tools/dev/mvnw -B -ntp -pl oryxos-boot test -Dtest=SpringScheduleAdapterTest`，共 8 项全部通过。

### Tests for User Story 2 ⚠️

- [X] T004 [P] [US2] 创建 `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/schedule/SpringScheduleAdapterTest.java`（`@Tag("us5-schedules")`），落地 `cronTrigger_usesExplicitTimezoneInsteadOfHostDefault`（固定 UTC 时钟对比 `Asia/Shanghai` 与 `America/New_York` 对同一 `0 0 9 * * *` 的下一次触发时刻）与 `closeRegistration_cancelsFutureAndClearsNextRunAt`（取消后 `nextRunAt()` 为 `null`）

### Implementation for User Story 2

- [X] T005 [US2] 在 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java` 引入 SLF4J `Logger`，在 `admit(...)` 的 `catch (RuntimeException error)` 分支输出脱敏错误日志（仅包含 `scheduleId`、分类错误码与异常类名，不输出原始异常消息、任务正文或凭据），保持 `RECORDING_FAILURE` 向上传播与 `finally` 释放锁语义不变
- [X] T006 [US2] 运行 `oryxos-core` 的 `AgentSchedulerTest`（6 项）与 `oryxos-boot` 的 `SpringScheduleAdapterTest`（2 项），确认全部由红转绿并验证脱敏日志不含敏感 canary

**Checkpoint**: User Story 1 与 User Story 2 全部通过，核心 harness 8 项全绿。

---

## Phase 5: User Story 3 - 测试分组同步、前序零回归与第 25 节课件修订建议（Priority: P2）

**Goal**: 将新增 8 项测试登记入 `us5-schedules` 测试分组，同步更新维护文档与验证表，并交付第 25 节课件修订建议文档。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp test -Dgroups=us5-schedules`，确认 26 项全部通过且测试报告门禁零偏差。

### Implementation for User Story 3

- [X] T007 [US3] 更新 `tools/dev/test-groups.json` 的 `us5-schedules` 分组，登记 `oryxos-core` 的 `AgentSchedulerTest`（6 项）与 `oryxos-boot` 的 `SpringScheduleAdapterTest`（2 项），总计 26 项
- [X] T008 [P] [US3] 更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`，同步 `us5-schedules` 分组说明与用例计数（18 → 26 项）
- [X] T009 [P] [US3] 编写 `specs/013-scheduler-boundary-refactor/lesson-25-revision.md`，逐项记录第 25 节课件与现行生产实现之间的保留偏差（类名与零 Spring 边界、`oryxos-scheduler`+`ONE_SHOT` 会话、工作区统一显式时区、提前包含第 28 节持久化/控制端点）、真实代码路径、8 项验收测试映射与 3 项剩余人工验收清单
- [X] T010 [US3] 运行 `./tools/dev/mvnw -B -ntp test -Dgroups=us5-schedules`，验证 26 项全部通过且 `check-test-reports.py` 门禁零偏差

**Checkpoint**: `us5-schedules` 分组门禁零偏差全绿，文档与修订建议完备。

---

## Phase 6: Polish & Cross-Cutting Concerns（全量门禁与六项证据 DoD）

**Purpose**: 执行全量构建、静态/安全扫描、质量基线检查、前序 16~24 节全量回归与 H4 六条不变量核查

- [X] T011 运行全量门禁 `./tools/dev/mvnw -B -ntp clean verify`（覆盖 Spotless、Checkstyle/P3C、SpotBugs、FindSecBugs、PMD 及前序第 16~24 节全部回归测试）并检查 `./tools/dev/quality-baseline --check-shrink 012-lesson24-sandbox-boundary`（以及对照 `origin/main`），确保零失败、零跳过、零新增基线告警
- [X] T012 执行 H4 六条全局不变量核查与 `oryxos-core` 零 Spring 依赖核查，汇总全部六项 DoD 证据写入 `specs/013-scheduler-boundary-refactor/evidence/final-verification.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)** → **Foundational (Phase 2)** → **US1 (Phase 3)** → **US2 (Phase 4)** → **US3 (Phase 5)** → **Polish (Phase 6)**
- 其中 T003（US1 测试）先于 T005（US2 日志补齐）执行，以验证脱敏错误日志断言真实捕获缺失行为；T004（`SpringScheduleAdapterTest`）可与 T003/T005 并行。
- Phase 5 内 T008 与 T009 可与 T007 并行，全部完成后由 T010 运行 `us5-schedules` 分组门禁。

### Parallel Opportunities

```bash
# Phase 4 并行示例：
Task T004: SpringScheduleAdapterTest（oryxos-boot）
Task T005: ScheduleCoordinator 脱敏错误日志（oryxos-core）

# Phase 5 文档并行示例：
Task T008: tools/dev/README.md + verification.md
Task T009: specs/013-scheduler-boundary-refactor/lesson-25-revision.md
```

### Implementation Strategy

- **MVP First**: Phase 1~4（T001~T006）即可完成全部第 25 节核心代码改动与 8 项验收 harness 测试闭环。
- **Full Delivery**: Phase 5~6（T007~T012）完成 `us5-schedules` 分组同步、第 25 节课件修订建议与全量 `clean verify` 六项证据收尾。
