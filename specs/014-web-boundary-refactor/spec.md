# Feature Specification: Web Service 边界对齐与验收 harness（对齐第 26 节课件与技术方案）

**Feature Branch**: `014-lesson26-web-boundary`（规格目录名 `014-web-boundary-refactor`；分支从包含第 16~25 节交付物的 `013-lesson25-scheduler-boundary` `e1ea17b` 切出）

**Created**: 2026-11-30

**Status**: Draft

**Input**: User description: "第26节需求：Web Service 与第一版管理平台——OryxOS 的对外 HTTP 门面与可视化运行入口。背景与价值：前序底座能力全部就位后，没有 Web Service 时 OryxOS 只能作为本地 CLI 使用，外部业务系统无法接入；通过薄层 REST API 暴露统一 Agent 引擎能力，并提供同源静态管理平台消费既有接口，使业务系统可通过标准 HTTP 集成连续对话、无状态调用与状态查询。沿用 008/010/011/013 边界对齐模式与本次开工软门禁确认的五项决策（A1~A5）：保留现行统一响应信封与异常处理契约、保留现行 Controller 拆分与 19 个端点契约及同源安全配置、保留现行原生静态管理台与既有契约测试、在 web 模块落地独立 MVC 切片验收 harness（SessionApiControllerTest、GlobalExceptionHandlerTest）并在 boot 模块落地真实上下文冒烟测试（WebSmokeIT），同步 us5-http-api 测试分组并交付第 26 节课件修订建议。"

## 背景与现状（规格输入）

本规格覆盖 OryxOS 的 **Web Service 对外门面边界（薄层 Controller 与 CLI/定时任务共享统一 Agent 引擎、统一异常单出口与 500 不泄漏内幕、请求大小与分页防呆限制、虚拟线程并发承载、OpenAPI 自动文档与同源静态管理平台）**，是一次**保持既有生产 HTTP 契约、OpenAPI 零差异与管理台能力不变**的边界对齐与验收 harness 落地。

输入是仓库内 `docs/第26节：Web Service 与第一版管理平台 实现与代码讲解.md`（下称“课件”）、`docs/TechnicalSolution.md`（§7、§10）与 2026-11-30 当前检出的代码。课件是教学示意，凡与已确认宪章 v1.0.0、技术方案 §7.1、既有生产 HTTP/OpenAPI/管理台契约及本次维护者软门禁确认结论（A1~A5）冲突处，以后者为准（见“保留的偏差与已确认决策”）。

### 课件原则与当前代码对照

| 课件 / 技术方案要求 | 当前实现 | 结论 |
| --- | --- | --- |
| 薄层 Controller，只做参数校验、响应包装、委托与错误处理，与 CLI / 定时任务共享同一套 Agent 执行引擎 | 各业务 Controller 仅校验请求参数与操作者标识，统一经运行时端口委托至统一 `AgentService` 入口，不复制推理循环、工具执行或模型调用逻辑 | 已满足；需在 `SessionApiControllerTest` 以离线 MVC 切片单测直接验证正常请求只委托一次、无夹带私货 |
| 异常出口唯一，统一标准 JSON 错误信封；500 绝不向外部吐出底层异常细节（如 SQLite 连接串） | 唯一全局异常切面把全部业务/校验/资源缺失/未知异常映射为统一 JSON 响应信封，未知 500 仅返回固定脱敏话术且将详情记入脱敏日志 | 已满足；**缺课件命名的 `GlobalExceptionHandlerTest` 切片单测，尤其缺“500 响应不含 `jdbc:sqlite` 等内部异常细节”独立回归用例** |
| 防呆限制：单条消息最大 32KB、Session 历史返回最多最近 100 条；Agent 调用最长 60 秒超时返回 504 | 已实现 32768 UTF-8 字节上限校验（超限返回 413）、空内容校验（返回 400）、历史分页上限 100 条及 60 秒执行截止返回 504 | 已满足；需在 `SessionApiControllerTest` 以快速切片测试直接锁死超 32KB、空内容、不存在会话与合法委托行为 |
| 开启虚拟线程承载同步阻塞并发，默认端口 8080，集成 OpenAPI 文档 | 应用配置已启用虚拟线程与默认 8080 端口，已集成 OpenAPI 3.0 文档与 Swagger UI，并有 `PublishedOpenApiTest` 锁死 19 操作 / 44 schema 零差异 | 已满足；需在 `WebSmokeIT` 验证真实上下文下关键查询端点、OpenAPI 文档、管理台入口与 SQLite 持久化装配可达 |
| 静态管理平台由服务直接托管在 `/admin`，不另建独立后端 | 已由服务端直接托管原生静态管理台（`/admin` → `/admin/` → `index.html`），仅调同源 `/api/v1/**`，已有 `AdminPageContractTest` 与浏览器端到端检查覆盖 | 已满足；按 A3 保留现状不回退运行控制，不在本节重写为 Vue/Vite |
| 验收 harness：`SessionApiControllerTest`、`GlobalExceptionHandlerTest`（MVC 切片，不碰模型不碰库）+ `WebSmokeIT`（真实上下文冒烟，不依赖模型） | `oryxos-web` 当前没有任何测试目录与切片单测；既有 HTTP 测试全部集中在启动模块的完整集成套件中 | **主要缺口：需落地三份课件命名测试类并纳入 `us5-http-api` 测试分组** |

### 保留的偏差与已确认决策（不按课件教学版改动）

| 课件写法 | 保留的已确认依据（A1~A5） |
| --- | --- |
| 新建 `GlobalExceptionHandler` 与三字段 `ErrorBody(errorCode, message, timestamp)`；超 32KB 返回 `400`；500 返回 `message="内部错误"` | **维护者已确认 A1**：技术方案 §7.1 已明确第 26 节复用既有统一响应信封、不另建 `ErrorBody`。保留现行五字段统一响应信封与 `ApiExceptionHandler`；超 32768 UTF-8 字节返回 HTTP 413 `MESSAGE_TOO_LARGE`（空内容返回 HTTP 400 `INVALID_INPUT`）；500 固定返回安全脱敏话术且不泄漏底层异常详情，确保既有 OpenAPI 44 schema 零差异与全部合同测试兼容 |
| 6 个 `*ApiController` 对应核心 10 端点；无 `X-Oryx-User-Id` 请求头；开放所有源 CORS | **维护者已确认 A2**：保留现行 7 个业务 Controller + 1 个静态入口 Controller 共 19 个端点契约（已完整涵盖核心 10 端点）、写操作显式 `X-Oryx-User-Id` 操作者标识，以及默认回环监听 `127.0.0.1:8080`、同源关闭跨源 CORS 的安全基线 |
| `/admin` 为纯只读 5 导航页（不含任何写操作）；`oryxos-admin-ui` skill 另规定 Vue 3 + Vite 深色主题 | **维护者已确认 A3**：保留现行已验证的原生 HTML + ES Module 静态管理台（含只读查询、手动运行、定时启停与故障人工恢复，符合宪章 I）及既有管理台与浏览器契约测试，本节不回退运行控制、不重写为 Vue/Vite |
| 三份验收测试均归于 Web 验收套件，其中切片测试使用中文方法名 | **维护者已确认 A4**：在 Web 模块增加测试作用域的切片测试支持，落地离线 `@WebMvcTest` 切片 `SessionApiControllerTest` 与 `GlobalExceptionHandlerTest`，在启动模块落地真实上下文 `@SpringBootTest` 的 `WebSmokeIT`；全部测试方法名使用语义等价英文名并通过 `@DisplayName` 保留课件中文原文 |
| 在当前节独立特性分支开发 | **维护者已确认 A5**：从包含第 16~25 节基线的 `013-lesson25-scheduler-boundary` 切出 `014-lesson26-web-boundary`（规格目录 `014-web-boundary-refactor`），全程保留工作区已有未提交文件不动 |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 会话接口薄层边界与防呆限制验收（Priority: P1）

平台维护者与业务集成方需要一套快速、离线、不触碰外部模型也不触碰数据库的 Web 层切片验收测试 `SessionApiControllerTest`，以确定性验证会话消息入口只做参数防呆校验、响应包装与统一委托：超 32KB 内容被拒且不进入引擎、空白或非法输入被拒且不进入引擎、会话不存在返回 404、合法消息请求严格触发一次后台执行委托（证明接入层没有夹带重复调用或私货逻辑），并覆盖历史查询分页上限校验。

**Why this priority**: 课件将“Controller 薄、与 CLI 共享同一引擎”与“32KB / 100 条防呆”列为 Web Service 第一要务；独立的 MVC 切片测试能在毫秒级锁定接入层边界，防止后续改动在 Controller 中偷加业务逻辑或破坏限流防呆。

**Independent Test**: 离线运行 Web 模块的 `SessionApiControllerTest`，不启动数据库、不连接任何模型服务，所有切片场景在秒级内执行并 100% 通过。

**Acceptance Scenarios**:

1. **Given** 一条 UTF-8 字节长度超过 32768 字节的会话消息请求，**When** 客户端向会话消息端点发起请求，**Then** 入口在进入执行层之前直接拒绝请求、返回 HTTP 413 与 `MESSAGE_TOO_LARGE` 统一信封，且底层运行时端口零调用。
2. **Given** 一条内容为空白、缺失操作者标识或会话 ID 格式非法的会话消息请求，**When** 客户端发起请求，**Then** 入口直接返回 HTTP 400 与 `INVALID_INPUT` 统一信封，且底层运行时端口零调用。
3. **Given** 底层运行时端口报告目标会话不存在（`NOT_FOUND`），**When** 客户端向该会话发送消息或查询会话历史，**Then** 入口返回 HTTP 404 与 `NOT_FOUND` 统一信封，响应结构完整一致。
4. **Given** 一条合法的会话消息请求且底层执行成功返回结果，**When** 客户端向会话消息端点发起请求，**Then** 入口返回 HTTP 200 与统一成功信封，且底层运行时端口的消息执行入口被调用恰好一次（入参会话 ID、用户标识与消息内容原样透传）。
5. **Given** 客户端请求会话历史时传入超过 100 的条数上限，**When** 入口校验分页参数，**Then** 入口拒绝请求返回 HTTP 400，且底层运行时端口零调用。

---

### User Story 2 - 全局异常单出口与 500 门面脱敏回归（Priority: P1）

外部业务系统对接 OryxOS 时，需要所有异常都经过唯一的全局异常出口返回固定结构的错误响应；尤其当系统内部发生未预期故障（例如底层数据库连接异常携带 `jdbc:sqlite:/data/oryxos.db` 等敏感路径或内部堆栈信息）时，对外 HTTP 500 响应必须使用统一安全话术，绝不能将内部异常细节泄漏给调用方。

**Why this priority**: 课件将“门面的分寸——内部异常细节绝不能出现在 500 响应里”定为第 26 节最值钱的核心回归测试；统一错误映射与不泄密是生产级 API 门面的安全底线。

**Independent Test**: 离线运行 Web 模块的 `GlobalExceptionHandlerTest`，无需数据库与模型即可逐类验证全部约定异常码映射、统一错误信封字段完整性，以及 500 响应绝对不含底层异常内幕文本。

**Acceptance Scenarios**:

1. **Given** 底层业务处理抛出未预期的内部异常（异常消息包含 `jdbc:sqlite:/data/oryxos.db connect failed` 等内幕信息），**When** 异常经全局异常处理器转为 HTTP 响应，**Then** 响应状态码为 HTTP 500，错误码为 `INTERNAL_ERROR`，响应消息为固定安全脱敏话术，包含完整统一信封字段（`code`、`message`、`data`、`timestamp`、`traceId`），且响应全文绝不包含 `jdbc:sqlite` 或任何底层异常原文。
2. **Given** 底层分别抛出参数错误（`INVALID_INPUT`）、资源不存在（`NOT_FOUND`）、消息过大（`MESSAGE_TOO_LARGE`）、Provider 不可用（`PROVIDER_UNAVAILABLE`）与执行超时（`EXECUTION_TIMEOUT` / `DEADLINE`），**When** 异常经全局异常处理器转换，**Then** 响应分别精确映射为 HTTP 400、404、413、503、504，且每条响应均符合统一 JSON 错误信封结构。
3. **Given** 请求体 JSON 格式非法或缺少必需请求头，**When** MVC 参数绑定阶段抛出输入异常，**Then** 全局异常处理器统一捕获并返回 HTTP 400 与 `INVALID_INPUT` 信封，不暴露框架默认错误页。
4. **Given** 底层业务错误消息中意外混入已登记的敏感凭据文本，**When** 全局异常处理器构造业务错误响应，**Then** 响应消息经过脱敏处理，不向调用方回显明文凭据。

---

### User Story 3 - 真实应用上下文 Web 冒烟验证、分组同步与第 26 节课件修订建议（Priority: P2）

平台维护者需要一套不依赖外部真实模型、但真实启动完整应用上下文与 SQLite 持久化装配的冒烟测试 `WebSmokeIT`，第一时间捕获 Bean 扫描范围、持久化仓库装配、虚拟线程开启、OpenAPI 暴露与管理台静态资源托管等集成断裂；同时同步测试分组登记与第 26 节课件修订建议文档，保证测试门禁计数零偏差与前序第 16~25 节零回归。

**Why this priority**: 课件特别强调 `WebSmokeIT` 能在不依赖外部模型的前提下真实触发完整容器与持久化装配（防止“仓库扫描为 0”等装配问题逃逸到手工启动阶段），并配合修订建议清晰交代教学示意与生产契约的对应关系。

**Independent Test**: 运行启动模块的 `WebSmokeIT` 及 `us5-http-api` 全部分组测试，确认离线可稳定通过且测试分组报告门禁零偏差。

**Acceptance Scenarios**:

1. **Given** 一个初始化完毕的临时工作区（无真实外部模型密钥、无需外网），**When** `WebSmokeIT` 启动真实 Web 应用上下文并依次请求 `/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools`，**Then** 四个端点均返回 HTTP 200 与统一信封，真实 SQLite 数据库文件已建库且持久化组件装配就绪，期间零外部模型调用。
2. **Given** 同一真实 Web 应用上下文，**When** 客户端请求 `/admin/` 静态管理台入口与 `/v3/api-docs` OpenAPI 文档端点，**Then** 管理台入口与 OpenAPI 3.0 文档均可正常返回 HTTP 200，且应用配置确认虚拟线程已开启。
3. **Given** 新增的三份验收测试类全部登记至 `us5-http-api` 测试分组并同步更新维护说明与第 26 节课件修订建议，**When** 运行 `us5-http-api` 分组与全量构建门禁，**Then** 测试分组计数零偏差、前序第 16~25 节测试零回归、静态与安全质量基线零新增告警。

---

### Edge Cases

- **UTF-8 多字节字符的 32KB 边界**：中文字符每个占 3 个 UTF-8 字节，字节上限按 UTF-8 编码后字节数（32768 字节）而非 Java 字符数判断；恰好 32768 字节必须放行，32769 字节必须被拒绝且不进入执行层。
- **异步执行通道内的未预期异常**：会话消息与 Agent 调用采用异步 Servlet 派发，当异步执行委托抛出非受检异常（含底层数据库路径等内幕消息）时，仍必须经同一全局异常处理器兜底返回脱敏 500 信封，不得绕过脱敏或返回裸栈。
- **记录存储故障（`RECORDING_FAILURE`）映射**：底层抛出持久化记录失败时，错误码必须收敛为受控对外错误码（`STORAGE_UNAVAILABLE`）并维持 500 语义，不暴露底层 SQL 错误细节。
- **Provider 前缀错误归一化**：各类 `PROVIDER_*` 细分错误在对外门面归一化为 `PROVIDER_UNAVAILABLE`（HTTP 503）或 `EXECUTION_TIMEOUT`（HTTP 504），不向调用方泄漏上游供应商实现细节。
- **会话历史分页越界**：`limit < 1` 或 `limit > 100`、`beforeSeq < 1` 均必须在接入层被拒绝并返回 HTTP 400，不得透传给底层查询。
- **无真实外部模型环境下的完整装配**：`WebSmokeIT` 运行时工作区仅含本地配置、无真实 LLM API Key，查询端点与管理台、OpenAPI 文档必须全部正常响应且不发起任何外网请求。

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: 系统 MUST 保留既有 Web Service 对外门面与生产 HTTP 契约：维持现有业务 Controller 拆分、19 个 REST 端点（含核心 10 端点：会话创建/发消息/查历史/归档、Agent 无状态调用、Profile/Memory/Tool 查询、health/info）、写操作 `X-Oryx-User-Id` 操作者标识、默认 `127.0.0.1:8080` 监听与同源无跨源 CORS 配置，以及 OpenAPI 3.0 文档（19 操作 / 44 schema 零差异）与虚拟线程开启配置。
- **FR-002**: 接入层 Controller MUST 保持薄层边界：仅负责请求参数与边界校验（消息非空且不超过 32768 UTF-8 字节、会话历史上限不超过 100 条、操作者标识与会话 UUID 合法）、响应信封包装与统一委托，所有会话与 Agent 执行均进入与 CLI 及定时任务共享的统一执行引擎，不得在 Controller 内复制模型调用或工具调度逻辑。
- **FR-003**: 系统 MUST 保持唯一的全局异常出口与统一五字段 JSON 响应信封（`code`、`message`、`data`、`timestamp`、`traceId`），不新增重复的错误信封类型；全部业务异常、参数绑定异常、缺失资源异常与未知异常必须按约定状态码（400/404/409/413/422/503/504/500）输出统一信封，其中 HTTP 500 响应 MUST 返回固定安全脱敏话术且绝不泄漏内部异常详情（如 SQLite JDBC 连接路径或堆栈）。
- **FR-004**: 系统 MUST 保留现行由服务端托管在 `/admin/` 下的原生静态管理台及其全部既有契约测试与浏览器验证测试，不在本节回退已有运行控制能力或重写前端技术栈。
- **FR-005**: 系统 MUST 在 Web 模块落地离线 MVC 切片验收测试 `SessionApiControllerTest`（打 `@Tag("us5-http-api")`，不依赖数据库与模型，英文方法名 + `@DisplayName` 保留课件中文原文），覆盖：消息超 32KB 拒绝且零委托、空白/非法输入返回 400 且零委托、会话不存在返回 404、合法请求仅委托执行恰好一次且返回成功信封、会话历史分页超 100 条返回 400。
- **FR-006**: 系统 MUST 在 Web 模块落地离线 MVC 切片验收测试 `GlobalExceptionHandlerTest`（打 `@Tag("us5-http-api")`，英文方法名 + `@DisplayName` 保留课件中文原文），覆盖：各约定异常到对应 HTTP 状态码（400/404/413/503/504/500）的映射与统一信封字段校验、输入解析失败统一转 400、业务错误消息脱敏，以及**原样落地核心安全回归——内部异常（含 `jdbc:sqlite:/data/oryxos.db`）触发 500 时返回 `INTERNAL_ERROR`、固定安全话术且响应全文不含 `jdbc:sqlite` 等任何内幕字样**。
- **FR-007**: 系统 MUST 在启动模块落地真实应用上下文冒烟测试 `WebSmokeIT`（打 `@Tag("us5-http-api")`，使用真实 Spring Boot 上下文与临时工作区、不依赖真实模型与外网），验证 `/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools`、`/admin/` 与 `/v3/api-docs` 真实链路可达，且真实持久化装配与虚拟线程配置生效、零外部模型调用。
- **FR-008**: 新增三份验收测试类的全部测试方法 MUST 登记入 `tools/dev/test-groups.json` 的 `us5-http-api` 分组，同步更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`，保持测试分组计数零偏差、前序第 16~25 节全部测试零回归、质量基线只减不增；且 MUST 交付第 26 节课件修订建议文档（`specs/014-web-boundary-refactor/lesson-26-revision.md`），完整记录 A1~A5 保留偏差、真实代码定位、测试映射与剩余人工验收项。

### 明确不做（边界）

- 不实现认证鉴权（API Key、JWT、SSO）、RBAC 权限控制、限流熔断、SSE 流式响应、WebSocket 或 Webhook 触发端点。
- 不实现 Profile/Agent 的 API 增删改端点（`/api/v1/agents` 生命周期管理属第 29/30 节范围）或 Memory 写入端点。
- 不新建与既有统一信封或异常处理器重复的对外生产类型（不新增 `ErrorBody`、`GlobalExceptionHandler` 或重命名既有 Controller），不修改已锁定的 OpenAPI 19 操作 / 44 schema 契约与数据库表结构。
- 不在本节重写或回退 `/admin/` 原生静态管理台，不新增任何运行时第三方依赖（仅在 Web 模块增加已受父工程版本托管的测试作用域切片测试依赖）。

### Key Entities *(include if feature involves data)*

- **统一响应信封（ApiResponse）**: 所有 HTTP 成功与错误响应共用的五字段顶层结构（`code`、`message`、`data`、`timestamp`、`traceId`），错误场景下 `data` 承载结构化错误详情（`ErrorDetail`）。
- **全局异常出口（ApiExceptionHandler）**: 唯一的 REST 异常转换切面，负责将领域异常、框架输入校验异常、缺失资源异常与未预期异常统一映射为规范 HTTP 状态码与脱敏信封。
- **请求防呆守卫（RequestLimits）**: 接入层无状态输入校验边界，强制执行 32768 UTF-8 字节单消息上限、1~100 条分页上限、可见 ASCII 操作者标识与严格 UUID 格式校验。
- **Web 运行时委托端口（WebRuntimePort）**: 隔离 Web 接入层与核心/持久化装配层的单一端口，保证所有业务 Controller 仅做参数校验与结果包装而不承载引擎逻辑。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Web 模块存在非空离线切片验收测试 `SessionApiControllerTest` 与 `GlobalExceptionHandlerTest` 且 100% 通过，完整覆盖超 32KB、400 输入校验、404 会话缺失、正常请求恰委托一次、全类异常状态码与统一信封校验，以及 500 响应绝对不泄漏 `jdbc:sqlite` 等内部异常细节。
- **SC-002**: 启动模块存在非空真实上下文冒烟测试 `WebSmokeIT` 且 100% 通过，在零外部模型调用前提下验证 `/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools`、`/admin/`、`/v3/api-docs`、SQLite 持久化装配与虚拟线程配置全部生效。
- **SC-003**: `us5-http-api` 分组测试（含原有 `HttpApiContractTest` 14 项、`DeadlineRaceTest` 1 项及本次新增全部用例）100% 通过，且测试分组报告门禁登记数量与实测数量零偏差；既有 `PublishedOpenApiTest`（19 操作 / 44 schema）与 `AdminPageContractTest` 100% 通过。
- **SC-004**: 前序第 16~25 节全部回归测试与全量构建门禁（含代码格式、静态规则、安全扫描与质量基线缩减检查）100% 通过，零运行时新增依赖、零新增静态/安全基线告警。
- **SC-005**: 第 26 节课件修订建议文档完整记录全部已确认保留偏差（A1~A5）、真实代码定位、验收测试映射与剩余人工验收项（真实模型端到端 curl、CLI/Web 跨入口共享查询、真实 503/504 故障注入、200 并发虚拟线程压测及浏览器目视 `/admin/` 与 `/swagger-ui.html`）。

## Assumptions

- 前序第 16、17、18、19、20、22、24、25 节全部交付物已在切出基线（`013-lesson25-scheduler-boundary` `e1ea17b`）上就位。
- 维护者已在开工软门禁阶段明确确认全部五项决策（A1~A5）：保留 `ApiExceptionHandler` + `ApiResponse` 与现行状态码/脱敏话术、保留现行 Controller 拆分与 19 端点及同源安全基线、保留现行 `/admin/` 原生静态管理台不动、在 Web 模块添加测试作用域切片测试依赖并落地三份验收测试类、从 `013-lesson25-scheduler-boundary` 切出 `014-lesson26-web-boundary`。
- 真实外部模型 curl 联调、真实 Provider 断网 503 / 真实超 60 秒 504 故障注入、200 并发压测与人工浏览器核查属于课件第五部分定义的人工确认项；自动化 harness 通过 MVC 切片、离线真实上下文冒烟与既有本地契约套件完成快速、确定性的回归判卷。
