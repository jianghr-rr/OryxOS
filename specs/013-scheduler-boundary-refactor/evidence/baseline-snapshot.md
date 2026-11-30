# Baseline Snapshot: 定时任务模块边界对齐与验收 harness（第 25 节）

- **Branch**: `013-lesson25-scheduler-boundary`（切自包含第 24 节交付物的 `012-lesson24-sandbox-boundary` `56e2f5f`）
- **Date**: 2026-11-30
- **JDK**: `openjdk version "21.0.13" 2026-10-20 LTS` (`/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home`)

## 1. 离线依赖树核查（`./tools/dev/mvnw -B -o -pl oryxos-core,oryxos-boot dependency:tree`）

- `oryxos-core`（compile）：`org.slf4j:slf4j-api:2.0.18`、`org.yaml:snakeyaml`（零 Spring 编译依赖）
- `oryxos-core`（test）：`org.springframework.boot:spring-boot-starter-test:3.5.16`（含 JUnit 5、Logback `ListAppender`、`org.mockito:mockito-core:5.17.0`、`org.springframework:spring-context:6.2.19`）
- `oryxos-boot`（compile）：`io.github.oryx-labs:oryxos-core:1.0.0-SNAPSHOT`、`org.springframework.boot:spring-boot-starter:3.5.16` → `org.springframework:spring-context:6.2.19`（含 `ThreadPoolTaskScheduler`、`CronTrigger`、`SimpleTriggerContext`）
- 结论：本节零新增第三方依赖。

## 2. `us5-schedules` 分组基线（`tools/dev/test-groups.json`）

- 现有必跑登记数：18 项（`oryxos-boot` `ScheduleIntegrationTest` 16 项 + `oryxos-storage` `ScheduleStorageContractTest` 2 项）。
- 预计本节新增 8 项（`oryxos-core` `AgentSchedulerTest` 6 项 + `oryxos-boot` `SpringScheduleAdapterTest` 2 项），变更后 `us5-schedules` 共 26 项。

## 3. 前序代码与软门禁确认

- 前序第 16、17、18、19、20、22、24 节核心交付物在当前分支均已存在。
- 四项软门禁决策已获维护者明确确认：
  1. 沿用 008/010/011 边界对齐模式：保留 `ScheduleCoordinator` / `ScheduleDefinition` / `ScheduleTimer` / `SpringScheduleAdapter` 与 `oryxos-core` 零 Spring 依赖，补齐失败脱敏日志、`AgentSchedulerTest`、`SpringScheduleAdapterTest` 及 `lesson-25-revision.md`。
  2. 保留现行生产调度身份与会话契约：`("scheduler", "oryxos-scheduler", agentName)` + 每次触发独立 `ONE_SHOT` 会话，记录为保留偏差。
  3. 保留现行时区约束：显式 `ZoneId` 传给 `CronTrigger`（独立于宿主时区），同时保持单条 schedule 时区与工作区 `runtime.timezone` 一致，记录为保留偏差。
  4. 基于 `012-lesson24-sandbox-boundary` 切出新分支 `013-lesson25-scheduler-boundary`（保留工作区已有未提交文件）。
