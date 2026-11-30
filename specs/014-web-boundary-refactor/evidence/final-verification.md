# Final Verification Evidence: Web Service 边界对齐与验收 harness（第 26 节）

- **Branch**: `014-lesson26-web-boundary`（切自 `013-lesson25-scheduler-boundary` `e1ea17b`）
- **Spec**: `specs/014-web-boundary-refactor/spec.md`
- **Date**: 2026-11-30
- **JDK**: `openjdk version "21.0.13" 2026-10-20 LTS`

## 1. 全量门禁 `mvn clean verify`（DoD 证据 1）

执行命令：

```bash
export ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home
./tools/dev/mvnw -B -ntp clean verify
./tools/dev/quality-baseline --check-shrink 013-lesson25-scheduler-boundary
```

关键结果：
- 全部 9 个业务/基础模块 + 父 POM `BUILD SUCCESS`（总耗时 10:43 min）：
  - `oryxos-core`: 67 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-provider`: 20 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-storage`: 30 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-memory`: 21 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-tool`: 64 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-web`: 9 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-cli`: 10 tests, 0 failures, 0 errors, 0 skipped
  - `oryxos-boot`: 127 tests, 0 failures, 0 errors, 0 skipped
  - **总计**：348 项唯一测试全绿，0 失败、0 错误、0 跳过。
- 报告门禁：`Test evidence PASS: 434 required cases; run 8d836b73-cb4e-4c33-9014-181fe72ee111`（其中 `us5-http-api` 26/26 全绿、`us5-published-contract` 19 操作 / 44 schema 零差异全绿、`us5-admin` 2/2 全绿）。
- 质量与安全门禁（Spotless + Checkstyle/P3C + PMD + SpotBugs + FindSecBugs）：
  - `Quality gate PASS: 444 baseline entries, 4054 report-only findings`
  - `Baseline did not grow against 013-lesson25-scheduler-boundary: 444 entries`

## 2. 课件验收 Harness 映射对号（DoD 证据 2）

| 测试类 | 所在模块 | 用例数 | 运行结果 | 关键回归对号 |
| --- | --- | --- | --- | --- |
| `SessionApiControllerTest` | `oryxos-web` | 5 | PASS (1.170 s) | 超 32768 UTF-8 字节拒绝且零委托（413）、空白/非法输入 400 且零委托、Session 不存在 404、合法请求（含 32768 边界）`runtime.message` 恰调一次、历史 `limit>100` 拒绝 |
| `GlobalExceptionHandlerTest` | `oryxos-web` | 4 | PASS (0.138 s) | **核心回归 `internalExceptionDetails_mustNeverLeakIn500Response`（`@DisplayName("内部异常细节_绝不能出现在500响应里")`）同步 + 异步双路径断言 `code=INTERNAL_ERROR`、固定安全话术且不含 `jdbc:sqlite`**；全类异常状态码与五字段信封；非法 JSON 400；已登记凭据脱敏 |
| `WebSmokeIT` | `oryxos-boot` | 2 | PASS (0.262 s) | 真实 Spring Boot 上下文（零外部模型）：`/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools`、`/admin`→`/admin/`、`/v3/api-docs` 均可达，SQLite/JPA 装配与 `spring.threads.virtual.enabled=true` 生效 |

## 3. 本节交付物存在性核对（DoD 证据 3）

- **代码（按 A1/A2 对齐现行生产实现）**：
  - REST Controller：`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/controller/{SessionController,AgentController,CapabilityController,SystemController,ExecutionController,ScheduleController,RuntimeController,AdminController}.java`
  - 异常单出口与统一信封：`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/api/{ApiExceptionHandler,ApiResponse,ContractDtos,PublicDtoMapper,RequestLimits,WebRuntimePort}.java`
  - OpenAPI 集成：`oryxos-web/src/main/java/io/github/oryxlabs/oryxos/web/openapi/{HttpContract,PublicSchemas,RuntimeOpenApi}.java` + `springdoc-openapi-starter-webmvc-ui:2.9.1`
- **测试（新增）**：
  - `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/WebMvcSliceConfig.java`
  - `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/SessionApiControllerTest.java`
  - `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/GlobalExceptionHandlerTest.java`
  - `oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/WebSmokeIT.java`
- **配置**：
  - `oryxos-boot/src/main/resources/application.yml`（`spring.threads.virtual.enabled=true`、`server.port=8080`、`server.address=127.0.0.1`、`springdoc.api-docs.version=OPENAPI_3_0`）
  - `RequestLimits.java`（32768 UTF-8 字节上限、1~100 历史分页上限）
- **前端（按 A3 保留现状）**：
  - `oryxos-web/src/main/resources/static/admin/{index.html,app.js,api.js,ui.js,read-views.js,control-views.js,styles.css}`
- **文档与分组同步**：
  - `tools/dev/test-groups.json`（`us5-http-api`: 15 → 26 项）
  - `tools/dev/README.md`、`specs/001-single-node-agent-runtime/verification.md`
  - `specs/014-web-boundary-refactor/lesson-26-revision.md`

## 4. 前序第 16~25 节回归证据（DoD 证据 4）

本次全量 `clean verify`（run `8d836b73-cb4e-4c33-9014-181fe72ee111`）完整回归前序全部本地组：
- 第 16 节（Provider）：`oryxos-provider` 20/20 PASS
- 第 17 节（ReAct）：`oryxos-core` 67/67 PASS
- 第 18 节（CLI & Session）：`oryxos-cli` 10/10 PASS、`oryxos-storage` 30/30 PASS
- 第 19/20/24 节（Notify / Tool / Sandbox）：`oryxos-tool` 64/64 PASS
- 第 22 节（Memory）：`oryxos-memory` 21/21 PASS
- 第 25 节（Scheduler）：`AgentSchedulerTest` 6/6、`SpringScheduleAdapterTest` 2/2、`ScheduleIntegrationTest` 16/16、`ScheduleStorageContractTest` 2/2 PASS
- 第 26 节既有与新增 Web 契约：`oryxos-web` 9/9、`WebSmokeIT` 2/2、`HttpApiContractTest` 14/14、`PublishedOpenApiTest` 2/2、`AdminPageContractTest` 2/2 PASS

## 5. H4 六条全局不变量自查（DoD 证据 5）

| 不变量 | 核查方法与实测结论 | 状态 |
| --- | --- | --- |
| ① 涉外 IO 首行过 `Sandbox.enforce` | 本节未修改任何工具执行代码；`oryxos-tool` 64 项（含 `WhitelistSandboxTest` 及四类工具零 IO 拦截回归）全绿 | PASS |
| ② LLM 调用成败落 `llm_calls`、工具执行成败落 `tool_invocations` | 本节未修改引擎与审计链路；HTTP 入口经 `WebRuntimePort` → `RuntimeHttpService` → `AgentService` 复用完整审计链，`HttpApiContractTest` / `HttpReadPathTest` 全绿 | PASS |
| ③ grep 无明文密钥 | `grep -rn "sk-[a-zA-Z0-9]" oryxos-web/src/main/ oryxos-boot/src/main/` 零命中；`GlobalExceptionHandlerTest` 仅在离线单测使用合成假 canary 并断言脱敏后不回显 | PASS |
| ④ `session_id` 只在 `SessionManager` 内拼接/生成 | 本节未修改 `SessionManager`；`SessionManagerTest` 回归全绿 | PASS |
| ⑤ 无 Reactor / WebFlux / `CompletableFuture` / 新增自建线程池 | `grep -rn "reactor\|WebFlux\|CompletableFuture" oryxos-web/src/` 零命中；新增切片测试复用既有 `HttpExecutionAdapter` 虚拟线程，零新增线程池 | PASS |
| ⑥ 无 Spring AI 自动工具执行路径 | 本节未触碰 `oryxos-provider`；`ProviderArchitectureGuardTest` 与 `ProviderToolSchemaTest` 回归全绿 | PASS |
| 附：模块依赖方向 | `grep -rn "oryxos-storage\|oryxos-boot" oryxos-web/pom.xml oryxos-web/src/main/` 零命中，`oryxos-web` 保持单向依赖 `oryxos-core` | PASS |

## 6. 剩余人工确认项（DoD 证据 6）

详见 `specs/014-web-boundary-refactor/lesson-26-revision.md` 第 3 节：
1. 配置真实 Provider 启动 `oryxos serve`，curl 走通真实模型发消息/invoke 与 SQLite 审计验账；
2. CLI 对话后经 `GET /api/v1/sessions/{id}` 确认跨入口共享存储；
3. 真实断网 Provider 拿到 503、真实构造超 60 秒调用拿到 504；
4. 高并发（200 并发）无状态 invoke 压测验证虚拟线程承载能力；
5. 浏览器打开 `http://127.0.0.1:8080/admin/` 与 `http://127.0.0.1:8080/swagger-ui.html` 目视核对。
