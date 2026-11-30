# 第 26 节课件修订建议与边界对齐映射（Web Service 与第一版管理平台）

- **对应规格**: `specs/014-web-boundary-refactor/spec.md`
- **对应课件**: `docs/第26节：Web Service 与第一版管理平台 实现与代码讲解.md`
- **对应技术方案**: `docs/TechnicalSolution.md` §7、§10
- **分支**: `014-lesson26-web-boundary`

## 1. 保留的偏差与已确认决策（A1~A5）

| # | 课件原写法 | 现行生产实现 | 真实代码定位 | 依据 |
| --- | --- | --- | --- | --- |
| A1 | 新建 `GlobalExceptionHandler` 与三字段 `ErrorBody(errorCode, message, timestamp)`；超 32KB → `400`；500 固定返回 `errorCode="INTERNAL_ERROR"`、`message="内部错误"` | 统一异常出口为 `ApiExceptionHandler`，成功与错误共用五字段信封 `ApiResponse<T>(code, message, data, timestamp, traceId)`（错误时 `data` 为 `ErrorDetail`）；超 32768 UTF-8 字节返回 **HTTP 413 `MESSAGE_TOO_LARGE`**（空/空白输入返回 **HTTP 400 `INVALID_INPUT`**）；未知 500 返回 `code="INTERNAL_ERROR"`、固定脱敏文案 `"Request failed; inspect runtime diagnostics"`（绝不泄漏 `jdbc:sqlite` 等底层异常原文）；`RECORDING_FAILURE` 收敛为 `STORAGE_UNAVAILABLE`（500）；`PROVIDER_*` 归一化为 `PROVIDER_UNAVAILABLE`（503）或 `EXECUTION_TIMEOUT`（504） | `oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/api/{ApiExceptionHandler,ApiResponse,ContractDtos,RequestLimits}.java` | `TechnicalSolution.md §7.1` 已明确“第 26 节复用 `ApiResponse`，不另建 `ErrorBody`”；维护者开工软门禁确认 A1；保持 `PublishedOpenApiTest` 19 操作 / 44 schema 零差异 |
| A2 | 6 个 `*ApiController` 对应核心 10 端点；无 `X-Oryx-User-Id` 请求头；开放 CORS `*` | 现行 7 个业务 Controller + `AdminController` 共 19 个 REST 操作（`SessionController`、`AgentController`、`CapabilityController`、`SystemController`、`ExecutionController`、`ScheduleController`、`RuntimeController`），已完整包含核心 10 端点并经 `WebRuntimePort` → `RuntimeHttpService` → `AgentService` 与 CLI/调度共享引擎；写操作强制 `X-Oryx-User-Id` 操作者标识（非登录认证）；`application.yml` 默认回环监听 `127.0.0.1:8080`、同源关闭跨源 CORS、开启 `spring.threads.virtual.enabled=true` | `oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/*.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/runtime/RuntimeHttpService.java`、`oryxos-boot/src/main/resources/application.yml` | spec 001 US5 生产契约与维护者软门禁确认 A2；避免破坏既有 OpenAPI/CLI/HTTP 契约并保持默认内网回环安全基线 |
| A3 | `/admin` 为纯只读 5 导航页（会话/Profile/Tool/记忆/状态，无任何写按钮）；`oryxos-admin-ui` skill 另规定 Vue 3 + Vite 深色主题 | 现行 `oryxos-web/src/main/resources/static/admin/` 已是无构建工具的纯原生 HTML + ES Module JS + CSS，由 `AdminController`（`/admin`→302 `/admin/`→`index.html`）托管，提供 6 导航视图（Agent、会话历史、共享记忆、定时任务、执行记录、故障与恢复），兼具只读查询与受控运行操作（手动运行 Agent、定时启停/立即执行、故障人工恢复），无编辑配置或建删 Agent 入口；已有 `AdminPageContractTest` 与 12 项真实浏览器端到端检查覆盖 | `oryxos-web/src/main/resources/static/admin/{index.html,app.js,api.js,ui.js,read-views.js,control-views.js,styles.css}`、`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/AdminController.java`、`oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/AdminPageContractTest.java` | 宪章 I（首版包含查询与运行控制管理台）与维护者软门禁确认 A3；不回退既有能力，也不在本节贸然重写前端 |
| A4 | 验收 harness 含中文测试方法名；`oryxos-web` 原无 `src/test/` 测试目录 | 在 `oryxos-web/pom.xml` 添加父 POM 托管的 `<scope>test</scope>` `spring-boot-starter-test`（零运行时依赖变化），落地真正 `@WebMvcTest` 切片 `SessionApiControllerTest`（5 项）与 `GlobalExceptionHandlerTest`（4 项），并在 `oryxos-boot` 落地 `@SpringBootTest` 的 `WebSmokeIT`（2 项）；全部方法名采用英文并通过 `@DisplayName` 保留课件中文原文 | `oryxos-web/pom.xml`、`oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/{WebMvcSliceConfig,SessionApiControllerTest,GlobalExceptionHandlerTest}.java`、`oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/WebSmokeIT.java` | `oryxos-lesson-dev` 英文方法名门禁 + 维护者软门禁确认 A4 |
| A5 | 课件提及 `/swagger-ui` 打开接口文档 | `springdoc-openapi-starter-webmvc-ui 2.9.1` 默认暴露 `/v3/api-docs`（OpenAPI 3.0.3）与 `/swagger-ui.html` / `/swagger-ui/index.html` | `oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/openapi/{HttpContract,PublicSchemas,RuntimeOpenApi}.java`、`oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/PublishedOpenApiTest.java` | `springdoc` 2.9.1 默认路由口径；建议课件同步写明 `/swagger-ui.html` 与 `/v3/api-docs` |

## 2. 验收 Harness 测试映射（全数归入 `us5-http-api` 分组，共 26 项）

| 课件验收点 | 实际测试类与英文方法名 | `@DisplayName` |
| --- | --- | --- |
| 超 32KB 拒绝且不进入底层引擎 | `SessionApiControllerTest#sendMessage_exceeding32KbUtf8_rejectedWithoutDelegating` | 发送消息超过32KB_被拒绝且不进入底层引擎 |
| 空白/非法输入返回 400 且不进入底层引擎 | `SessionApiControllerTest#sendMessage_blankOrInvalidInput_returns400WithoutDelegating` | 发送消息空白或非法参数_返回400且不进入底层引擎 |
| Session 不存在 → 404 | `SessionApiControllerTest#sendMessage_sessionNotFound_returns404` | 发送消息目标会话不存在_返回404统一信封 |
| 正常请求底层引擎恰被调用一次（Controller 无私货） | `SessionApiControllerTest#sendMessage_validRequest_delegatesExactlyOnce` | 正常发送消息_底层引擎恰被调用一次 |
| 历史返回最多 100 条防呆限制 | `SessionApiControllerTest#getHistory_limitExceeding100_returns400WithoutDelegating` | 查询会话历史超过100条上限_返回400且不查库 |
| **核心回归：500 响应绝不含内部异常细节（同步 + 异步双路径）** | `GlobalExceptionHandlerTest#internalExceptionDetails_mustNeverLeakIn500Response` | 内部异常细节_绝不能出现在500响应里 |
| 各类异常映射到约定状态码 + 统一信封字段 | `GlobalExceptionHandlerTest#knownDomainErrors_mapToContractStatusAndEnvelope` | 各类约定异常映射到标准HTTP状态码与统一信封 |
| 非法 JSON 请求体统一 400 信封 | `GlobalExceptionHandlerTest#malformedRequestBody_returns400InvalidInputEnvelope` | 非法JSON请求体_统一返回400信封不暴露框架错误页 |
| 业务异常消息中的已登记敏感凭据脱敏 | `GlobalExceptionHandlerTest#businessErrorContainingRegisteredSecret_isRedacted` | 业务异常消息中的已登记敏感凭据_对外响应必须脱敏 |
| 真实上下文冒烟：`/health`、`/info`、`/profiles`、`/tools` + SQLite/JPA 装配 + 虚拟线程 | `WebSmokeIT#coreReadEndpointsAndJpaWiring_reachableWithoutExternalModel` | 真实上下文冒烟_核心查询端点与SQLite持久化装配可达 |
| 真实上下文冒烟：`/admin/` 托管与 `/v3/api-docs` 可达 | `WebSmokeIT#adminConsoleAndOpenApiDocs_servedByRealWebContext` | 真实上下文冒烟_管理台静态入口与OpenAPI文档可达 |
| 既有生产端到端 HTTP 契约（19 操作 / 44 schema / 真实 60s 504 / 持久化恢复） | `HttpApiContractTest`（14 项）+ `DeadlineRaceTest`（1 项）；联动 `PublishedOpenApiTest`（2 项）与 `AdminPageContractTest`（2 项） | 覆盖全量真实端口 HTTP 契约、OpenAPI 零差异与管理台静态服务 |

## 3. 剩余人工确认项（对应课件“五、怎么用，做完怎么验”）

1. **真实模型端到端 curl 链路**：配置真实 Provider 启动 `oryxos serve`，使用 curl 完整走通建会话、发消息、查历史、归档、无状态 `POST /api/v1/agents/{name}/invoke` 及只读查询，核查 SQLite 中 `sessions`、`llm_calls`、`tool_invocations` 均有完整记录。
2. **CLI 与 Web 共享存储**：先通过 `oryxos chat` 进行对话，再调用 `GET /api/v1/sessions/{id}` 确认可查到同一条完整对话历史。
3. **真实故障注入（503 / 504）**：断掉真实外部 Provider 验证返回 503 `PROVIDER_UNAVAILABLE`；构造真实超 60 秒外部调用验证返回 504 `EXECUTION_TIMEOUT`。
4. **虚拟线程高并发压测**：对无状态 invoke 执行高并发请求（如 200 并发），确认虚拟线程平稳扛住且审计表无漏账。
5. **浏览器目视核查**：访问 `http://127.0.0.1:8080/admin/` 与 `http://127.0.0.1:8080/swagger-ui.html`，确认管理台渲染真实工作区数据、无编辑配置或建删 Agent 假按钮，且 OpenAPI 交互文档齐全。
