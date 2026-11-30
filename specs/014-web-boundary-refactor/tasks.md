---
description: "Task list for Lesson 26 Web Service boundary alignment and acceptance harness"
---

# Tasks: Web Service 边界对齐与验收 harness（第 26 节）

**Input**: Design documents from `/specs/014-web-boundary-refactor/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `quickstart.md`

**Tests**: 本功能明确要求落地第 26 节验收 harness（`SessionApiControllerTest`、`GlobalExceptionHandlerTest` 与 `WebSmokeIT`），遵循 harness 先行原则，全部测试方法名使用英文并以 `@DisplayName` 保留课件中文原文。

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`)
- Include exact file paths in descriptions

## Phase 1: Setup（基线核查与快照）

**Purpose**: 固化离线依赖树、`us5-http-api` 现有基线（15 项）与 A1~A5 软门禁确认结论

- [X] T001 记录 `oryxos-web` / `oryxos-boot` 离线依赖树、`us5-http-api` 现有 15 项基线及 A1~A5 软门禁决策到 `specs/014-web-boundary-refactor/evidence/baseline-snapshot.md`

---

## Phase 2: Foundational（Web 测试基础设施就位）

**Purpose**: 为 `oryxos-web` 启用父 POM 托管的测试作用域切片测试依赖，建立最小 `@WebMvcTest` 切片配置与确定性异步响应等待辅助类

**⚠️ CRITICAL**: User Story 1 与 User Story 2 的 MVC 切片测试依赖本阶段完成

- [X] T002 在 `oryxos-web/pom.xml` 中添加 `<scope>test</scope>` 的 `org.springframework.boot:spring-boot-starter-test`（复用父 POM 3.5.16 托管版本，零运行时依赖变更）
- [X] T003 创建 `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/WebMvcSliceConfig.java`，提供 `oryxos-web` 离线 `@WebMvcTest` 切片所需的最小 `@SpringBootConfiguration` / `@EnableAutoConfiguration` 配置（注册 `Redactor`、`PublicDtoMapper`、`ApiExceptionHandler` 与真实 `HttpExecutionAdapter`），并提供基于 `AsyncListener` + `CountDownLatch` 的确定性 `MockAsyncContext` 完成等待辅助方法

**Checkpoint**: `oryxos-web` 测试基础设施就位，可独立编译并运行离线 `@WebMvcTest` 切片测试。

---

## Phase 3: User Story 1 - 会话接口薄层边界与防呆限制验收（Priority: P1）🎯 MVP

**Goal**: 在 `oryxos-web` 落地课件命名的 `@WebMvcTest` 切片测试 `SessionApiControllerTest`（5 项，打 `@Tag("us5-http-api")`），离线验证 32768 UTF-8 字节边界、空白/非法输入 400、会话不存在 404、正常请求恰委托 `WebRuntimePort.message(...)` 一次且参数透传，以及历史查询 `limit` 1~100 上限防呆。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-web test -Dtest=SessionApiControllerTest`，5 项在离线秒级执行并 100% 通过。

### Tests for User Story 1（Harness 先行）⚠️

- [X] T004 [US1] 创建 `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/SessionApiControllerTest.java`（`@WebMvcTest(controllers = SessionController.class)` + `@ContextConfiguration(classes = WebMvcSliceConfig.class)` + `@Tag("us5-http-api")`），使用 `@MockitoBean WebRuntimePort` 落地 5 项英文方法名 + `@DisplayName` 切片测试：`sendMessage_exceeding32KbUtf8_rejectedWithoutDelegating`（32769 UTF-8 字节含多字节中文 → 413 `MESSAGE_TOO_LARGE` 且 `runtime` 零调用）、`sendMessage_blankOrInvalidInput_returns400WithoutDelegating`（空白内容/非法 UUID/缺失 `X-Oryx-User-Id` → 400 `INVALID_INPUT` 且 `runtime` 零调用）、`sendMessage_sessionNotFound_returns404`（委托抛 `NOT_FOUND` → 404 `NOT_FOUND` 五字段统一信封）、`sendMessage_validRequest_delegatesExactlyOnce`（含恰好 32768 UTF-8 字节放行 → 200 `OK` 且 `runtime.message(...)` 恰被调用 1 次）、`getHistory_limitExceeding100_returns400WithoutDelegating`（`limit=101` 与 `limit=0` → 400 `INVALID_INPUT` 且 `runtime.history` 零调用）
- [X] T005 [US1] 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-web test -Dtest=SessionApiControllerTest`，确认 5 项切片测试全部通过且零数据库/模型依赖

**Checkpoint**: User Story 1 验收 harness 5 项独立通过。

---

## Phase 4: User Story 2 - 全局异常单出口与 500 门面脱敏回归（Priority: P1）

**Goal**: 在 `oryxos-web` 落地课件命名的 `@WebMvcTest` 切片测试 `GlobalExceptionHandlerTest`（4 项，打 `@Tag("us5-http-api")`），离线验证全部约定异常到 HTTP 状态码与五字段统一信封的映射、非法 JSON 解析统一转 400、业务异常凭据脱敏，以及原样落地“500 响应绝不泄漏 `jdbc:sqlite` 等内部异常细节”核心安全回归。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-web test -Dtest=GlobalExceptionHandlerTest`，4 项在离线秒级执行并 100% 通过。

### Tests for User Story 2（Harness 先行）⚠️

- [X] T006 [P] [US2] 创建 `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/GlobalExceptionHandlerTest.java`（`@WebMvcTest(controllers = {SessionController.class, CapabilityController.class})` + `@ContextConfiguration(classes = WebMvcSliceConfig.class)` + `@Tag("us5-http-api")`），使用 `@MockitoBean WebRuntimePort` 落地 4 项英文方法名 + `@DisplayName` 切片测试：`internalExceptionDetails_mustNeverLeakIn500Response`（`@DisplayName("内部异常细节_绝不能出现在500响应里")`，同时覆盖同步查询路径与异步发送消息路径抛出 `IllegalStateException("jdbc:sqlite:/data/oryxos.db connect failed")` → 500、`code=INTERNAL_ERROR`、`message="Request failed; inspect runtime diagnostics"`、五字段齐全且响应全文绝不含 `jdbc:sqlite`）、`knownDomainErrors_mapToContractStatusAndEnvelope`（覆盖 `INVALID_INPUT`→400、`NOT_FOUND`→404、`MESSAGE_TOO_LARGE`→413、`PROVIDER_UNAVAILABLE`/`PROVIDER_REJECTED`→503、`EXECUTION_TIMEOUT`/`DEADLINE`→504、`RECORDING_FAILURE`→500 `STORAGE_UNAVAILABLE` 及五字段信封）、`malformedRequestBody_returns400InvalidInputEnvelope`（非法 JSON 请求体 → 400 `INVALID_INPUT` 统一信封）、`businessErrorContainingRegisteredSecret_isRedacted`（已登记凭据 canary 出现在 `OryxError` 消息中 → 响应体脱敏不含明文 canary）
- [X] T007 [US2] 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-web test -Dtest=SessionApiControllerTest,GlobalExceptionHandlerTest`，确认 `oryxos-web` 全部 9 项切片测试全绿

**Checkpoint**: User Story 1 与 User Story 2 共 9 项离线 MVC 切片测试全绿。

---

## Phase 5: User Story 3 - 真实应用上下文 Web 冒烟验证、分组同步与第 26 节课件修订建议（Priority: P2）

**Goal**: 在 `oryxos-boot` 落地 `@SpringBootTest` 真实上下文冒烟测试 `WebSmokeIT`（2 项，打 `@Tag("us5-http-api")`），离线验证核心查询端点、`/admin/`、`/v3/api-docs`、虚拟线程配置与真实 SQLite/JPA 装配；同步 `us5-http-api` 测试分组登记与维护文档，并交付第 26 节课件修订建议。

**Independent Test**: 运行 `./tools/dev/mvnw -B -ntp test -Dgroups=us5-http-api`，确认 26 项（原有 15 项 + 新增 11 项）全绿且测试报告门禁零偏差。

### Tests for User Story 3（Harness 先行）⚠️

- [X] T008 [P] [US3] 创建 `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/WebSmokeIT.java`（`@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@DynamicPropertySource` 指定临时初始化工作区 + `@Tag("us5-http-api")`），落地 2 项英文方法名 + `@DisplayName` 真实上下文冒烟测试：`coreReadEndpointsAndJpaWiring_reachableWithoutExternalModel`（验证 `/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools` 均返回 200 且统一信封正确，`StorageLifecycle.availability().available()`、`RuntimeGate.State.READY`、SQLite 文件落盘、`spring.threads.virtual.enabled=true` 生效且零外部模型调用）、`adminConsoleAndOpenApiDocs_servedByRealWebContext`（验证 `/admin`→302 `/admin/`、`/admin/`→200 HTML 且含 `运行控制台`、`/v3/api-docs`→200 OpenAPI `3.0.3` 且包含 `/api/v1/health`、`/api/v1/profiles`、`/api/v1/tools`）
- [X] T009 [US3] 运行 `./tools/dev/mvnw -B -ntp -pl oryxos-boot test -Dtest=WebSmokeIT`，确认 2 项真实上下文冒烟测试离线全绿

### Implementation & Alignment for User Story 3

- [X] T010 [US3] 更新 `tools/dev/test-groups.json` 的 `us5-http-api` 分组，登记 `oryxos-web` 的 `SessionApiControllerTest`（5 项）、`GlobalExceptionHandlerTest`（4 项）与 `oryxos-boot` 的 `WebSmokeIT`（2 项），总计 26 项（保持 `us5-http` 既有登记不变）
- [X] T011 [P] [US3] 更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`，同步 `us5-http-api` 分组说明与用例计数（15 → 26 项）
- [X] T012 [P] [US3] 编写 `specs/014-web-boundary-refactor/lesson-26-revision.md`，逐项记录第 26 节课件与现行生产实现之间的已确认保留偏差（A1~A5）、真实代码定位、11 项新增验收测试与既有契约测试映射，以及 5 项剩余人工验收清单
- [X] T013 [US3] 运行 `./tools/dev/mvnw -B -ntp test -Dgroups=us5-http-api` 与 `./tools/dev/mvnw -B -ntp test -Dgroups=us5-published-contract,us5-admin`，验证 `us5-http-api`（26 项）与 OpenAPI/Admin 回归全绿且 `check-test-reports.py` 门禁零偏差

**Checkpoint**: `us5-http-api` 分组门禁零偏差全绿，OpenAPI 19 操作 / 44 schema 与 `/admin/` 管理台零回归，修订建议完备。

---

## Phase 6: Polish & Cross-Cutting Concerns（全量门禁与六项证据 DoD）

**Purpose**: 执行全量构建、格式与静态/安全扫描、质量基线检查、前序第 16~25 节全量回归与 H4 六条不变量核查

- [X] T014 运行 `./tools/dev/mvnw -B -ntp spotless:apply`（如需要）及全量门禁 `./tools/dev/mvnw -B -ntp clean verify`（覆盖全部 9 模块测试、Spotless、Checkstyle/P3C、SpotBugs、FindSecBugs、PMD 及前序第 16~25 节全量回归），并运行 `./tools/dev/quality-baseline --check-shrink 013-lesson25-scheduler-boundary` 确认零失败、零跳过、零新增基线告警
- [X] T015 执行 H4 六条全局不变量逐条核查、`oryxos-web` 无 storage/boot 反向依赖核查与“本节交付物”逐项存在性核对，将全部六项 DoD 证据写入 `specs/014-web-boundary-refactor/evidence/final-verification.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)** → **Foundational (Phase 2)** → **US1 (Phase 3)** & **US2 (Phase 4)**（Phase 2 完成后可并行）→ **US3 (Phase 5)**（T008/T009 可与 US1/US2 并行；T010~T013 依赖 T005、T007、T009）→ **Polish (Phase 6)**
- T002（`oryxos-web/pom.xml` 增加 test 依赖）与 T003（`WebMvcSliceConfig`）阻塞 T004 与 T006。
- T011（维护文档更新）与 T012（`lesson-26-revision.md`）可与 T010 并行，完成后由 T013 统一跑分组门禁。

### Parallel Opportunities

```bash
# Phase 3~5 测试编写并行示例（T002/T003 完成后）：
Task T004: SessionApiControllerTest（oryxos-web）
Task T006: GlobalExceptionHandlerTest（oryxos-web）
Task T008: WebSmokeIT（oryxos-boot）

# Phase 5 文档并行示例：
Task T011: tools/dev/README.md + specs/001-single-node-agent-runtime/verification.md
Task T012: specs/014-web-boundary-refactor/lesson-26-revision.md
```

### Implementation Strategy

- **MVP First**: Phase 1~4（T001~T007）完成 `oryxos-web` 测试基础设施与 9 项离线 MVC 切片验收 harness（含 500 不泄漏核心安全回归）。
- **Full Delivery**: Phase 5~6（T008~T015）补齐 `WebSmokeIT` 真实上下文冒烟、`us5-http-api` 分组同步、第 26 节课件修订建议与全量 `clean verify` 六项证据收尾。
