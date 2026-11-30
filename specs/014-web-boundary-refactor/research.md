# Research: Web Service 边界对齐与验收 harness（第 26 节）

**Feature**: `014-web-boundary-refactor` (`014-lesson26-web-boundary`)  
**Date**: 2026-11-30

## 1. 现有 Web Service 与管理台实现核查

- **Controller 与端点集合**（`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/`）：
  - `SessionController`：`POST /api/v1/sessions`（201）、`GET /api/v1/sessions`、`GET /api/v1/sessions/{id}`、`DELETE /api/v1/sessions/{id}`、`POST /api/v1/sessions/{id}/messages`（异步 Servlet 派发）。
  - `AgentController`：`POST /api/v1/agents/{name}/invoke`。
  - `CapabilityController`：`GET /api/v1/profiles`、`GET /api/v1/memory`、`GET /api/v1/tools`。
  - `SystemController`：`GET /api/v1/health`、`GET /api/v1/info`。
  - `ExecutionController`、`ScheduleController`、`RuntimeController`：共组成 19 个 REST 操作，由 `RuntimeOpenApi` + `PublicSchemas` 生成 OpenAPI 3.0.3 规范，并由 `PublishedOpenApiTest` 锁死与 `specs/001-single-node-agent-runtime/contracts/http-api.json` 零差异（19 操作 / 44 schema）。
  - `AdminController`：`GET /admin` → `302 /admin/`，`GET /admin/` → `forward:/admin/index.html`，托管 `oryxos-web/src/main/resources/static/admin/` 原生 HTML + ES Module 静态管理台。
- **薄层委托与引擎共享**：
  - 全部业务 Controller 仅依赖 `WebRuntimePort` 与 `HttpExecutionAdapter`；运行时在 `oryxos-boot` 由 `RuntimeHttpService` 将消息/调用统一路由到 `AgentService`，与 CLI（`CliChannelAdapter`）和定时调度（`ScheduleCoordinator`）共享同一推理与持久化引擎。
- **统一响应信封与全局异常出口**：
  - `ApiResponse<T>(String code, String message, T data, Instant timestamp, String traceId)`：成功与错误共用统一五字段信封（符合 `TechnicalSolution.md §7.1` “26 节复用、不另建 `ErrorBody`”）。
  - `ApiExceptionHandler`（`@RestControllerAdvice`）：
    - `OryxError` 按 `status(code)` 映射：`INVALID_INPUT` → 400、`NOT_FOUND` → 404、`SESSION_BUSY`/`SESSION_ARCHIVED`/`SESSION_IDENTITY_MISMATCH`/`AGENT_UNAVAILABLE` 等 → 409、`MESSAGE_TOO_LARGE` → 413、`EXECUTION_FAILED`/`ITERATION_LIMIT` → 422、`PROVIDER_UNAVAILABLE`（含非超时 `PROVIDER_*` 归一化）/ `EXECUTION_PAUSED` / `OVERLOADED` / `MEMORY_UNAVAILABLE` → 503、`DEADLINE`/`EXECUTION_TIMEOUT`/`PROVIDER_TIMEOUT` → 504、`RECORDING_FAILURE` → `STORAGE_UNAVAILABLE`（500）。
    - 业务错误消息统一经过 `Redactor.redact(...)` 脱敏。
    - 框架输入绑定异常（`HttpMessageNotReadableException`、`ServletRequestBindingException`、`MethodArgumentTypeMismatchException`、`MethodArgumentNotValidException`）统一转 400 `INVALID_INPUT`。
    - `NoResourceFoundException` 统一转 404 `NOT_FOUND`。
    - 未知 `Exception` 统一记录脱敏错误日志并返回 HTTP 500、`code="INTERNAL_ERROR"`、`message="Request failed; inspect runtime diagnostics"`，绝不将 `e.getMessage()` 暴露给调用方。
- **防呆限制（`RequestLimits`）与虚拟线程配置（`application.yml`）**：
  - `RequestLimits.text(String)`：空/空白抛 `INVALID_INPUT`（400）；UTF-8 字节数 `> 32768` 抛 `MESSAGE_TOO_LARGE`（413）。
  - `RequestLimits.limit(Integer)`：缺省 `100`，允许范围 `1..100`，越界抛 `INVALID_INPUT`（400）。
  - `oryxos-boot/src/main/resources/application.yml`：`spring.threads.virtual.enabled=true`、`server.address=127.0.0.1`、`server.port=8080`、`springdoc.api-docs.version=OPENAPI_3_0`。

## 2. 锁定 BOM 依赖核查

已执行离线依赖树核查：

```bash
ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home \
  ./tools/dev/mvnw -B -o -pl oryxos-web,oryxos-boot dependency:tree \
  '-Dincludes=org.springframework.boot:*,org.springdoc:*,org.springframework.ai:*,org.xerial:*'
```

核实结果：
- `oryxos-web` 当前 compile 依赖：`spring-boot-starter-web:3.5.16`、`springdoc-openapi-starter-webmvc-ui:2.9.1`、`spring-boot-starter-validation:3.5.16`；尚无 `spring-boot-starter-test`。
- `oryxos-boot` 已有 `spring-boot-starter-test:3.5.16:test`（托管于父 POM `spring-boot-starter-parent:3.5.16`，且已存在于 `.oryxos-dev/repository` 离线缓存中）。
- **Decision**: 按已确认决策 A4，在 `oryxos-web/pom.xml` 增加 `<scope>test</scope>` 的 `org.springframework.boot:spring-boot-starter-test`（零版本声明、复用父 POM 托管版本、零新增运行时或第三方库）。
- **Rationale**: 使 `oryxos-web` 自身能够运行真正的 `@WebMvcTest` 切片测试（`MockMvc` + `@MockitoBean`），与课件“只起 MVC 层、mock 掉底层服务、不碰模型不碰库”完全一致。
- **Alternatives considered**: 将全部测试放到 `oryxos-boot`；但会导致 `oryxos-web` 仍无任何模块内测试且无法以独立 Web 切片秒级验证。

## 3. `@WebMvcTest` 与 `HttpExecutionAdapter.executeAsync` 兼容性核查（H3）

通过 `javap -c` 核实本地依赖 `spring-test:6.2.19` 的 `org.springframework.mock.web.MockAsyncContext`：
- `SessionController#message` 在同步校验 `uuid(id)`、`user(user)`、`text(input.content())` 后，调用 `HttpExecutionAdapter#executeAsync(request, response, ...)`。
- 若前置校验失败（空白内容、超 32768 UTF-8 字节、非法 UUID、缺少 `X-Oryx-User-Id`），异常在进入 `executeAsync` 前同步抛出，由 `@RestControllerAdvice` `ApiExceptionHandler` 直接拦截并返回同步 HTTP 响应（400 / 413）。
- 若前置校验通过，`executeAsync` 调用 `request.startAsync(request, response)` 在虚拟线程中执行 `WebRuntimePort#message(...)`，随后将 `ResponseEntity<?>` 写入 `response.getOutputStream()`（`writeDirect`）并调用 `async.complete()`；若 `WebRuntimePort#message(...)` 抛出 `OryxError`（如 `NOT_FOUND`）或未知 `RuntimeException`（如 `IllegalStateException("jdbc:sqlite:/data/oryxos.db connect failed")`），`executeAsync` 通过同一个 `ApiExceptionHandler.response(e)` 构造脱敏响应并写入 `response` 后调用 `async.complete()`。
- `MockAsyncContext.complete()` 会设置 `mockRequest.setAsyncStarted(false)` 并逐个回调已注册的 `AsyncListener#onComplete`。
- **Decision**: 在 `oryxos-web/src/test` 中定义一个测试用 `@SpringBootConfiguration @EnableAutoConfiguration` 切片配置（显式导入目标 Controller、`ApiExceptionHandler`、`Redactor`、`PublicDtoMapper` 与真实 `HttpExecutionAdapter`，使用 `@MockitoBean` 注入 `WebRuntimePort`）；针对 `POST /api/v1/sessions/{id}/messages` 的异步响应封装一个基于 `AsyncListener` + `CountDownLatch`（并处理已完成竞态）的确定性等待辅助方法，直接断言 `MockHttpServletResponse` 的状态码与 JSON 响应体。
- **Rationale**: 既能验证同步路径（`@RestControllerAdvice` 拦截），也能验证异步执行通道内抛出的 `NOT_FOUND` / `500` 异常走同一脱敏出口，零 sleep、零 flakiness。
- **Alternatives considered**: Mock 掉 `HttpExecutionAdapter`；会跳过 `executeAsync` 内部的 `ApiExceptionHandler.response(e)` 与响应序列化，验证力度不够。

## 4. `WebSmokeIT` 与 `test-groups.json` 归属核查

- `oryxos-boot` 已有 `OryxOsApplicationTest` 示例：使用 `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@DynamicPropertySource` 指定临时 `oryxos.root`，由 `WorkspaceInitializer` 初始化空 `providers: {}` 工作区，可离线启动完整 Spring Boot 上下文、自动装配 SQLite/JPA 与全部 9 个模块，期间零外部模型调用。
- `tools/dev/test-groups.json` 中 `us5-http-api` 当前登记 15 项（`HttpApiContractTest` 14 项 + `DeadlineRaceTest` 1 项）；`us5-http` 聚合组另行登记特定标记 `@Tag("us5-http")` 的方法。
- **Decision**: 新增三份测试类均仅打 `@Tag("us5-http-api")`（不打 `@Tag("us5-http")`），并同步登记入 `tools/dev/test-groups.json` 的 `us5-http-api` 分组（不扰动 `us5-http` 既有登记），确保 `check-test-reports.py` 对两个分组均零偏差。
- **Rationale**: 与第 25 节 `us5-schedules`（只打 `@Tag("us5-schedules")`、不扰动 `us5-http`）的做法保持完全一致。
