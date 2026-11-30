# Data Model & Harness Mapping: Web Service 边界对齐与验收 harness（第 26 节）

**Feature**: `014-web-boundary-refactor`  
**Date**: 2026-11-30

## 1. Web 层核心边界模型（保留现行生产契约，零表结构变更）

### 1.1 `ApiResponse<T>`（统一五字段响应信封）

| 字段 | 类型 | 约束 | 说明 |
| --- | --- | --- | --- |
| `code` | `String` | 非空 | 成功固定 `"OK"`；错误为稳定对外错误码（如 `INVALID_INPUT`、`NOT_FOUND`、`MESSAGE_TOO_LARGE`、`PROVIDER_UNAVAILABLE`、`EXECUTION_TIMEOUT`、`STORAGE_UNAVAILABLE`、`INTERNAL_ERROR`） |
| `message` | `String` | 非空，已脱敏 | 成功固定 `"OK"`；未知 500 固定 `"Request failed; inspect runtime diagnostics"`；业务错误经 `Redactor.redact` 脱敏 |
| `data` | `T` | 成功为业务 DTO；错误为 `ErrorDetail` | 错误时包含 `code`、`message` 及可选 `executionId` / `recordingStatus` / `nextAction` |
| `timestamp` | `Instant` | ISO-8601 非空 | 响应生成时间（禁用时间戳数字序列化） |
| `traceId` | `String` | 非空 | 请求链路追踪标识（来自 `RequestTrace.currentOrNew()`） |

### 1.2 `ApiExceptionHandler` 状态码与脱敏映射表

| 异常 / 错误码来源 | 对外 `code` | HTTP 状态码 | `message` 策略 |
| --- | --- | --- | --- |
| `OryxError("INVALID_INPUT", ...)` / 框架参数绑定异常 | `INVALID_INPUT` | `400` | 脱敏后业务消息 / 固定输入错误文案 |
| `OryxError("NOT_FOUND", ...)` / `NoResourceFoundException` | `NOT_FOUND` | `404` | 脱敏后业务消息 / `"Resource does not exist"` |
| `OryxError("SESSION_BUSY" / "SESSION_ARCHIVED" / "SESSION_IDENTITY_MISMATCH" / ...)` | 原错误码 | `409` | 脱敏后业务消息 |
| `OryxError("MESSAGE_TOO_LARGE", ...)`（> 32768 UTF-8 字节） | `MESSAGE_TOO_LARGE` | `413` | `"Content exceeds 32768 UTF-8 bytes"` |
| `OryxError("EXECUTION_FAILED" / "ITERATION_LIMIT", ...)` | 原错误码 | `422` | 脱敏后业务消息 |
| `OryxError("PROVIDER_UNAVAILABLE" / "PROVIDER_REJECTED" / "PROVIDER_PROTOCOL" / "PROVIDER_AUTHENTICATION" / "EXECUTION_PAUSED" / "OVERLOADED" / "MEMORY_UNAVAILABLE")` | `PROVIDER_*` 归一化为 `PROVIDER_UNAVAILABLE`；其余保持原码 | `503` | 脱敏后业务消息 |
| `OryxError("DEADLINE" / "EXECUTION_TIMEOUT" / "PROVIDER_TIMEOUT")` | 归一化为 `EXECUTION_TIMEOUT` | `504` | 脱敏后业务消息 |
| `OryxError("RECORDING_FAILURE", ...)` | 收敛为 `STORAGE_UNAVAILABLE` | `500` | 脱敏后业务消息 |
| 任意非 `OryxError` 的未知 `Exception`（如 `IllegalStateException("jdbc:sqlite:...")`） | `INTERNAL_ERROR` | `500` | 固定 `"Request failed; inspect runtime diagnostics"`（**绝不泄漏 `e.getMessage()`**） |

### 1.3 `RequestLimits` 输入边界规则

| 校验方法 | 合法边界 | 违规结果 |
| --- | --- | --- |
| `RequestLimits.text(String)` | 非 null、非空白、UTF-8 字节长度 `<= 32768` | 空/空白 → 400 `INVALID_INPUT`；`> 32768` 字节 → 413 `MESSAGE_TOO_LARGE` |
| `RequestLimits.limit(Integer)` | `null`（默认 `100`）或 `1 <= limit <= 100` | `< 1` 或 `> 100` → 400 `INVALID_INPUT` |
| `RequestLimits.before(Long)` | `null` 或 `>= 1` | `< 1` → 400 `INVALID_INPUT` |
| `RequestLimits.user(String)` | 非空、1..128 码点、无 ISO 控制字符 | 违规 → 400 `INVALID_INPUT` |
| `RequestLimits.uuid(String)` | 严格规范 UUID 字符串 | 违规 → 400 `INVALID_INPUT` |

## 2. 验收 Harness 测试映射（新增 3 类共 11 项，全部归入 `us5-http-api`）

| 测试类 | 模块 | 英文方法名 | `@DisplayName`（保留课件口径） | 覆盖守点 |
| --- | --- | --- | --- | --- |
| `SessionApiControllerTest` | `oryxos-web` | `sendMessage_exceeding32KbUtf8_rejectedWithoutDelegating` | 发送消息超过32KB_被拒绝且不进入底层引擎 | 32769 UTF-8 字节（含多字节中文边界）→ 413 `MESSAGE_TOO_LARGE`，`runtime` 零调用 |
| `SessionApiControllerTest` | `oryxos-web` | `sendMessage_blankOrInvalidInput_returns400WithoutDelegating` | 发送消息空白或非法参数_返回400且不进入底层引擎 | 空白内容 / 非法 UUID / 缺失 `X-Oryx-User-Id` → 400 `INVALID_INPUT`，`runtime` 零调用 |
| `SessionApiControllerTest` | `oryxos-web` | `sendMessage_sessionNotFound_returns404` | 发送消息目标会话不存在_返回404统一信封 | 异步委托抛 `NOT_FOUND` → 404 `NOT_FOUND` 统一信封 |
| `SessionApiControllerTest` | `oryxos-web` | `sendMessage_validRequest_delegatesExactlyOnce` | 正常发送消息_底层引擎恰被调用一次 | 恰好 32768 字节/正常请求 → 200 `OK`，`runtime.message(...)` 恰调用 1 次且参数透传 |
| `SessionApiControllerTest` | `oryxos-web` | `getHistory_limitExceeding100_returns400WithoutDelegating` | 查询会话历史超过100条上限_返回400且不查库 | `limit=101` 与 `limit=0` → 400 `INVALID_INPUT`，`runtime.history` 零调用 |
| `GlobalExceptionHandlerTest` | `oryxos-web` | `internalExceptionDetails_mustNeverLeakIn500Response` | 内部异常细节_绝不能出现在500响应里 | 课件原样核心回归：抛 `IllegalStateException("jdbc:sqlite:/data/oryxos.db connect failed")`（同时覆盖同步与异步路径）→ 500、`code=INTERNAL_ERROR`、固定安全话术、全文不含 `jdbc:sqlite` |
| `GlobalExceptionHandlerTest` | `oryxos-web` | `knownDomainErrors_mapToContractStatusAndEnvelope` | 各类约定异常映射到标准HTTP状态码与统一信封 | 400(`INVALID_INPUT`) / 404(`NOT_FOUND`) / 413(`MESSAGE_TOO_LARGE`) / 503(`PROVIDER_UNAVAILABLE`) / 504(`EXECUTION_TIMEOUT`/`DEADLINE`) / 500(`RECORDING_FAILURE`→`STORAGE_UNAVAILABLE`)，五字段信封齐全 |
| `GlobalExceptionHandlerTest` | `oryxos-web` | `malformedRequestBody_returns400InvalidInputEnvelope` | 非法JSON请求体_统一返回400信封不暴露框架错误页 | 非法 JSON → 400 `INVALID_INPUT` 统一信封 |
| `GlobalExceptionHandlerTest` | `oryxos-web` | `businessErrorContainingRegisteredSecret_isRedacted` | 业务异常消息中的已登记敏感凭据_对外响应必须脱敏 | 已登记凭据 canary 出现在业务异常消息中 → 响应体绝不回显明文 canary |
| `WebSmokeIT` | `oryxos-boot` | `coreReadEndpointsAndJpaWiring_reachableWithoutExternalModel` | 真实上下文冒烟_核心查询端点与SQLite持久化装配可达 | `@SpringBootTest` 真实上下文：`/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools` 均 200，SQLite 建库且 `StorageLifecycle`/`RuntimeGate` 就绪，虚拟线程已启用 |
| `WebSmokeIT` | `oryxos-boot` | `adminConsoleAndOpenApiDocs_servedByRealWebContext` | 真实上下文冒烟_管理台静态入口与OpenAPI文档可达 | `/admin`→302 `/admin/`、`/admin/`→200 HTML、`/v3/api-docs`→200 OpenAPI `3.0.3`（含核心端点路径） |
