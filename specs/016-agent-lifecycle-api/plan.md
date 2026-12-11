# Implementation Plan: Web Service 动态管理 Agent（第 30 节）

**Branch**: `016-lesson30-agent-lifecycle` | **Date**: 2026-12-09 | **Spec**: [spec.md](file:///Users/jianghaoran/github/OryxOS/specs/016-agent-lifecycle-api/spec.md)
**Input**: Feature specification from `specs/016-agent-lifecycle-api/spec.md`

## Summary

在延续第 29 节单目录自足模型（`.oryxos/agents/<name>/AGENT.md`）与现行生产类边界的前提下，补齐第 30 节“Web Service 动态管理 Agent”的完整闭环：
1. **`oryxos-core`（零框架依赖）**：
   - 扩展 `AgentCatalog`：新增 `exists(String)`、`find(String)`、`remove(String)`；
   - 扩展 `ScheduleCoordinator`：新增 `unregisterProfile(AgentProfile)`，注销并关闭第 29 节留存的活动定时句柄，同时对账持久态（保留历史 `schedule_events`）；
   - 新增 `AgentStore` 接口与 `WorkspaceAgentStore` 实现：负责 `.oryxos/agents/<name>/AGENT.md` 的写入、原始读取、创建失败回滚删除，以及删除时将整个目录归档到 `.oryxos/archive/<name>-<timestamp>/`（不物理删）；
   - 新增 `AgentLifecycleService`：编排 `create`（四步按序 + 失败回滚）、`list`、`get`、`update`（局部合并 + 定时变更先 `unregisterProfile` 再 `registerProfile` + 失败回滚）、`delete`（严格按“注销定时 → 移出目录 → 归档目录”顺序）。
2. **`oryxos-web`**：
   - 在已有 `AgentController` 上新增 5 个端点：`POST /api/v1/agents`、`GET /api/v1/agents`、`GET /api/v1/agents/{name}`、`PUT /api/v1/agents/{name}`、`DELETE /api/v1/agents/{name}`（保留原有 `POST /api/v1/agents/{name}/invoke`）；
   - 扩展 `WebRuntimePort`、`ContractDtos` 与 `ApiExceptionHandler`（`AGENT_ALREADY_EXISTS` 映射 HTTP 400，统一走 `ApiResponse` 信封）；
   - 在现有原生静态管理台 `oryxos-web/src/main/resources/static/admin/` 的 Agent 页补齐“新建 Agent 表单、查看/编辑定义、删除（带二次确认）”管理能力，保持零构建链路与 CSP 约束。
3. **`oryxos-boot`**：
   - 装配 `WorkspaceAgentStore` 与 `AgentLifecycleService`，在 `RuntimeHttpService` 中对接 `WebRuntimePort` 的 5 个新方法；
   - 同步 OpenAPI 契约测试（`PublishedOpenApiTest`）与测试分组清单（`tools/dev/test-groups.json`）。
4. **验收测试与文档**：
   - `oryxos-core` 新增 `AgentLifecycleServiceTest`（Mockito `InOrder` 与异常回滚断言，英文方法名 + `@DisplayName` 保留课件中文原文）；
   - `oryxos-web` 新增 `AgentApiControllerTest`（`@WebMvcTest` 覆盖 CRUD 端点薄转发、冲突 400、不存在 404 及统一错误信封）；
   - 交付第 30 节课件修订建议 `specs/016-agent-lifecycle-api/lesson-30-revision.md`。

## Technical Context

**Language/Version**: JDK 21（避开 P3C/ASM 无法解析的 Java 18+ 语法形态，如增强 switch `default ->`；静态检查是构建门禁）
**Primary Dependencies**: Spring Boot 3.x + Spring AI Alibaba（父 POM BOM 锁定；本节不新增任何第三方依赖）、SQLite + Spring Data JPA（本节不新增或修改表结构）
**Storage**: SQLite（手工建表脚本，不依赖 `hibernate.ddl-auto=update`）+ 工作区文件系统（`.oryxos/agents/<name>/AGENT.md` 与 `.oryxos/archive/`）
**Testing**: JUnit 5 + Mockito + Spring `@WebMvcTest`；测试策略按课件“验收 harness”执行：`AgentLifecycleServiceTest`、`AgentApiControllerTest`（覆盖创建四步顺序、名称冲突拒绝不写文件、第③步失败回滚已写文件、删除先停定时再移索引再归档、更新定时先注销后注册、Web 端点 400/404 统一信封），单测默认跑、集成冒烟打 `@Tag("integration")` CI 跳过；实现完成定义为 `mvn clean verify` 全绿
**Target Platform**: 单机 JVM（macOS / Linux）
**Project Type**: Maven 多模块企业级单体（本节触及 `oryxos-core`、`oryxos-web`、`oryxos-boot`、`tools/dev/`、`specs/`）
**Performance Goals**: 生命周期 CRUD 为毫秒级本地文件 + 内存索引操作；不引入额外线程池或异步框架
**Constraints**: `oryxos-core` 零 Spring 依赖；凭证走环境变量占位，不落明文；无 Reactor/`CompletableFuture`/自建线程池；无 Spring AI 自动工具执行路径；管理台严格遵守 `default-src 'self'` CSP
**Scale/Scope**: 单机多 Agent 工作区动态管理

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. 单机内核优先，范围明确**: PASS — 严格聚焦第 30 节 Agent CRUD 生命周期与管理台增删改查，不引入鉴权/RBAC/版本历史/dry-run/文件监听。
- **II. ReAct 与工具执行由 OryxOS 统一掌控**: PASS — 不改动 ReAct 循环与工具执行链路。
- **III. 能力职责分离，依赖通过契约连接**: PASS — 延续单目录模型（`.oryxos/agents/<name>/AGENT.md`），`AgentLifecycleService` 归 `oryxos-core`（零 Spring 依赖），`AgentController` 通过 `WebRuntimePort` 委托，`oryxos-boot` 负责装配。
- **IV. 工具操作受控，凭证与数据边界明确**: PASS — `WorkspaceAgentStore` 强制校验名称正则与路径规范化防目录穿越；归档与写盘均限定在工作区根目录内；通知配置沿用环境变量占位符与脱敏。
- **V. 分阶段落实审计，持久化结果可恢复**: PASS — 删除采用归档至 `.oryxos/archive/` 而非物理删除，且 `ScheduleCoordinator.unregisterProfile` 仅将配置状态置为未配置，不删除历史 `schedule_events`、`llm_calls`、`tool_invocations`。
- **VI. 每个用户故事都可演示、可检查**: PASS — `AgentLifecycleServiceTest`、`AgentApiControllerTest`、`AdminPageContractTest` 与 `mvn clean verify` 提供可重复离线验收证据。
- **VII. 规格、方案、任务与实现保持一致**: PASS — 四项架构差异已通过软门禁确认，并在 `lesson-30-revision.md` 留痕。

## Project Structure

### Documentation (this feature)

```text
specs/016-agent-lifecycle-api/
├── spec.md                              # 功能规格说明
├── plan.md                              # 本实现计划
├── research.md                          # Phase 0 调研与设计决策
├── data-model.md                        # Phase 1 数据模型与状态转换
├── quickstart.md                        # Phase 1 验收与快速运行指南
├── contracts/
│   └── agent-lifecycle-api.md           # Phase 1 REST API 与核心契约
├── checklists/
│   └── requirements.md                  # 规格质量检查单
├── lesson-30-revision.md                # 第 30 节课件修订建议（实现阶段交付）
└── tasks.md                             # Phase 2 任务拆解（下一步生成）
```

### Source Code (repository root)

```text
oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/
├── agent/
│   ├── AgentCatalog.java                # 修改：新增 exists(String) / find(String) / remove(String)
│   ├── AgentStore.java                  # 新增：工作区 Agent 目录读写、回滚删除与归档接口
│   ├── WorkspaceAgentStore.java         # 新增：基于 .oryxos/agents/<name>/ 与 .oryxos/archive/ 的安全文件系统实现
│   └── AgentLifecycleService.java       # 新增：create（四步编排+回滚）/ list / get / update / delete（严守时序）
└── schedule/
    └── ScheduleCoordinator.java         # 修改：新增 unregisterProfile(AgentProfile) 注销句柄并保留历史审计

oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/
└── agent/
    └── AgentLifecycleServiceTest.java   # 新增：课件验收 harness（InOrder、冲突拒绝、注册失败回滚、删除时序、更新定时先注销后注册）

oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/
├── api/
│   ├── ApiExceptionHandler.java         # 修改：AGENT_ALREADY_EXISTS 映射 HTTP 400
│   ├── ContractDtos.java                # 修改：新增 CreateAgentInput / UpdateAgentInput / AgentDetail / AgentDeleted 等 DTO
│   └── WebRuntimePort.java              # 修改：新增 listAgents / createAgent / getAgent / updateAgent / deleteAgent
├── controller/
│   └── AgentController.java             # 修改：补齐 POST/GET/GET{name}/PUT{name}/DELETE{name} /api/v1/agents
└── resources/static/admin/
    ├── index.html                       # 修改：新增 Agent 新建/编辑与删除确认对话框及页脚文案同步
    ├── app.js                           # 修改：接线 Agent 管理操作刷新逻辑
    ├── read-views.js                    # 修改：Agent 列表改走 GET /api/v1/agents 并增加新建/查看编辑/删除按钮
    ├── control-views.js                 # 修改：实现 Agent 新建/编辑表单提交与二次确认删除
    └── styles.css                       # 修改：补齐表单与危险删除确认样式

oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/
└── AgentApiControllerTest.java          # 新增：@WebMvcTest 验收 harness（CRUD 薄转发、冲突 400、不存在 404、统一信封）

oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/
├── config/
│   └── WebApiConfiguration.java         # 修改：装配 WorkspaceAgentStore 与 AgentLifecycleService
└── runtime/
    └── RuntimeHttpService.java          # 修改：实现 WebRuntimePort 的 5 个 Agent 生命周期委托方法

oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/
├── PublishedOpenApiTest.java            # 修改：同步新增 5 个 /api/v1/agents 端点后的契约计数与校验（保留原 19 个端点零漂移）
└── AdminPageContractTest.java           # 修改：补充验证管理台包含新建/编辑/删除交互元素与 GET /api/v1/agents 端点

tools/dev/
└── test-groups.json                     # 修改：登记 AgentLifecycleServiceTest 与 AgentApiControllerTest
```

## Complexity Tracking

无宪章违规项，无需额外复杂度豁免说明。
