# Implementation Plan: 插件化 Agent 定义与运行时注册能力

**Branch**: `015-lesson29-plugin-agent` | **Date**: 2026-12-05 | **Spec**: [spec.md](file:///Users/jianghaoran/github/OryxOS/specs/015-plugin-agent-runtime/spec.md)
**Input**: Feature specification from `specs/015-plugin-agent-runtime/spec.md`

## Summary

在遵循宪章 v1.0.0 与 `docs/TechnicalSolution.md` §11.1~11.2（“一个目录 = 一个 Agent”）的前提下，补齐第 29 节课件要求的底座运行时注册能力与验收 harness：
1. 在 `oryxos-core` 的 `AgentCatalog` 上新增线程安全的运行时注册方法 `register(Path)` 与 `register(AgentProfile)`，与启动加载复用同一套 `AgentDefinitionReader` + 工具/定时校验逻辑，保证非法定义在两条路径下的错误类型与消息完全一致；
2. 在 `oryxos-core` 的 `ScheduleCoordinator` 上新增 `registerProfile(AgentProfile)`，与启动 `initialize()` 复用同一段对账与定时注册逻辑，并将活动句柄留存在 `registrations` 句柄表中（提供包内只读视图 `scheduledTasks()` 供验证），为第 30 节更新/注销铺路；
3. 在 `AgentDefinitionReader` / `AgentCatalog` 加载与运行时注册链路中补齐 `required_tools` 与 `AgentProfile.tools()` 一致性检查（支持 `skills/*.md` 子指令及 `AGENT.md` 可选字段），缺失时输出明确 WARN 日志且不越权授予；
4. 落地 `examples/agents/daily-greeting/` 声明式示例目录（`AGENT.md` + `skills/greeting-style.md`）；
5. 在 `oryxos-core` 落地课件点名的三个验收测试类（`ProfileRegistryRuntimeTest`、`AgentSchedulerRegisterTest`、`SkillConsistencyTest`），同步 `tools/dev/test-groups.json`，并交付 `lesson-29-revision.md`。

## Technical Context

**Language/Version**: JDK 21（避开 P3C/ASM 无法解析的 Java 18+ 语法形态，如增强 switch `default ->`）
**Primary Dependencies**: Spring Boot 3.x + Spring AI Alibaba（已在父 POM BOM 锁定；本节改动集中在零框架依赖的 `oryxos-core`，不新增任何第三方依赖）、SQLite + Spring Data JPA（本节不改动表结构）
**Storage**: SQLite（手工建表脚本，不依赖 `hibernate.ddl-auto=update`；本节不新增或修改表）
**Testing**: JUnit 5 + Logback `ListAppender`（离线单测默认跑，集成冒烟打 `@Tag("integration")` CI 跳过）；实现完成定义为 `mvn clean verify` 全绿（含 Spotless / Checkstyle / P3C / SpotBugs / FindSecBugs / PMD）
**Target Platform**: 单机 JVM（macOS / Linux）
**Project Type**: Maven 多模块企业级单体（9 模块，本节仅触及 `oryxos-core`、`examples/`、`tools/dev/`、`specs/`）
**Performance Goals**: 核心运行时注册与单测均为毫秒级内存/本地文件操作
**Constraints**: 核心模块 `oryxos-core` 保持零 Spring 依赖；凭证走环境变量占位符，不落明文；无 Reactor/`CompletableFuture`/自建线程池；不新增 HTTP 端点（留待第 30 节）
**Scale/Scope**: 单机多 Agent 工作区；本节交付运行时注册能力、一致性告警、示例目录与 3 个核心验收测试类

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. 单机内核优先，范围明确**: PASS — 聚焦单机核心底座运行时注册，不引入分布式协调、Skill 市场或工作流引擎。
- **II. ReAct 与工具执行由 OryxOS 统一掌控**: PASS — 不改动 ReAct 循环与工具执行路径，无自动工具执行路径。
- **III. 能力职责分离，依赖通过契约连接**: PASS — 坚持“一个目录 = 一个 Agent”（`AGENT.md` + 可选 `skills/*.md`），Skill/正文仅作上下文输入，绝不注册为可执行工具；`oryxos-core` 零 Spring 依赖。
- **IV. 工具操作受控，凭证与数据边界明确**: PASS — `skills/*.md` 扫描强制拒绝符号链接与目录穿越；`required_tools` 缺失仅告警不自动放宽工具授权；示例使用 `${TEAM_WEBHOOK_URL}` 占位符，无明文凭证。
- **V. 分阶段落实审计，持久化结果可恢复**: PASS — 不破坏既有审计与持久化表结构；`ScheduleCoordinator.registerProfile` 同步执行 `ScheduleStore.reconcile`。
- **VI. 每个用户故事都可演示、可检查**: PASS — 三个 P1 故事由 `ProfileRegistryRuntimeTest`、`AgentSchedulerRegisterTest`、`SkillConsistencyTest` 离线可重复验证；P2 故事由 `daily-greeting` 示例与 `mvn clean verify` 验收。
- **VII. 规格、方案、任务与实现保持一致**: PASS — 已通过开工软门禁向维护者确认全部 4 项偏差决策，并在 `lesson-29-revision.md` 留痕。

## Project Structure

### Documentation (this feature)

```text
specs/015-plugin-agent-runtime/
├── plan.md                          # 本实现计划
├── research.md                      # Phase 0 调研与设计决策
├── data-model.md                    # Phase 1 数据模型与状态转换
├── quickstart.md                    # Phase 1 验收与快速运行指南
├── contracts/
│   └── runtime-registration.md      # Phase 1 运行时注册与一致性告警契约
├── checklists/
│   └── requirements.md              # 规格质量检查单
├── lesson-29-revision.md            # 第 29 节课件修订建议（实现阶段交付）
└── tasks.md                         # Phase 2 任务拆解（下一步生成）
```

### Source Code (repository root)

```text
oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/
├── agent/
│   ├── AgentCatalog.java                # 修改：线程安全索引 + register(Path) / register(AgentProfile) 复用启动校验
│   ├── AgentDefinitionReader.java       # 修改：抽出可复用校验入口 + 集成 required_tools 一致性检查
│   └── SkillConsistencyChecker.java     # 新增（package-private）：扫描 AGENT.md 与 skills/*.md 的 required_tools 并输出缺失告警
└── schedule/
    └── ScheduleCoordinator.java         # 修改：并发 definitions + registerProfile(AgentProfile) + 包内只读句柄视图 scheduledTasks()

oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/
├── agent/
│   ├── ProfileRegistryRuntimeTest.java  # 新增：运行时注册可见性 + 启动与运行时校验一致性回归
│   └── SkillConsistencyTest.java        # 新增：required_tools 缺失告警、无告警与 daily-greeting 示例校验
└── schedule/
    └── AgentSchedulerRegisterTest.java  # 新增：单 Agent 定时注册句柄留存、cron/时区传递与重复注册无泄漏

examples/agents/daily-greeting/
├── AGENT.md                             # 新增：晨间问候 Agent 声明式定义（仅 notify 工具、环境变量占位）
└── skills/
    └── greeting-style.md                # 新增：晨间问候子指令（含 required_tools: [notify]）

tools/dev/
└── test-groups.json                     # 修改：登记新增的 3 个测试类及方法
```

**Structure Decision**: 严格遵循第 29 节模块落位表——运行时注册方法落在 `oryxos-core` 既有类，示例目录落在 `examples/agents/daily-greeting/`（工作区 `.oryxos/agents/` 的版本受控参照物），不新增对外 public 生产类型，不改动其他模块。

## Complexity Tracking

无宪章违规项，无需额外复杂度豁免说明。
