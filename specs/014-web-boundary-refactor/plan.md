# Implementation Plan: Web Service 边界对齐与验收 harness（对齐第 26 节课件与技术方案）

**Branch**: `014-lesson26-web-boundary` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/014-web-boundary-refactor/spec.md`

## Summary

第 26 节的 Web Service 与第一版管理平台主体已在 `spec 001` 以生产级形态落地：HTTP 接入层位于 `oryxos-web`（7 个业务 REST Controller + `AdminController`、统一五字段 `ApiResponse`、`ApiExceptionHandler`、`RequestLimits`、`HttpExecutionAdapter`、`RuntimeOpenApi` + `springdoc-openapi` 及 `static/admin/` 原生管理台），装配层位于 `oryxos-boot`（`WebApiConfiguration`、`RuntimeHttpService`、`application.yml` 已开启 `spring.threads.virtual.enabled=true` 与默认端口 8080）。但存在明确缺口：
1. `oryxos-web` 模块尚无任何 `src/test/` 测试目录，缺少课件验收 harness 要求的独立离线 MVC 切片测试 `SessionApiControllerTest` 与 `GlobalExceptionHandlerTest`（特别是“500 响应绝对不泄漏 `jdbc:sqlite` 等内部异常细节”的核心回归）；
2. `oryxos-boot` 尚无课件命名的真实上下文冒烟测试 `WebSmokeIT`（不依赖外部模型直接验证 `/health`、`/info`、`/profiles`、`/tools`、`/admin/`、`/v3/api-docs`、虚拟线程及 SQLite/JPA 装配）；
3. 缺少第 26 节课件修订建议与测试映射文档（清晰交代 A1~A5 已确认保留偏差）。

沿用 008/010/011/013 边界对齐模式与本次开工软门禁已确认的五项决策（A1~A5），本次以**保持既有生产 HTTP 契约、OpenAPI 19 操作 / 44 schema 与管理台能力零破坏、零新增运行时依赖**的方式完成四件事：

1. **为 `oryxos-web` 增加测试作用域切片测试支持**：
   - 在 `oryxos-web/pom.xml` 添加 `<scope>test</scope>` 的 `org.springframework.boot:spring-boot-starter-test`（复用父 POM `spring-boot-starter-parent:3.5.16` 托管版本，零新增第三方库、零运行时依赖变化）。
2. **在 `oryxos-web` 落地两份离线 `@WebMvcTest` 切片验收 harness**：
   - `SessionApiControllerTest`（5 项，`@Tag("us5-http-api")`）：覆盖超 32768 UTF-8 字节拒绝且零委托（413）、空白/非法参数返回 400 且零委托、目标会话不存在返回 404、合法请求仅委托 `WebRuntimePort.message(...)` 恰好一次（含 32768 字节边界放行）并返回 200 统一信封、历史查询超过 100 条返回 400 且零委托。
   - `GlobalExceptionHandlerTest`（4 项，`@Tag("us5-http-api")`）：覆盖全部约定异常状态码与五字段统一信封映射、非法 JSON 统一转 400、业务异常消息中已登记凭据脱敏，以及**原样落地核心安全回归——内部异常携带 `jdbc:sqlite:/data/oryxos.db connect failed` 触发 500 时返回 `INTERNAL_ERROR`、固定安全话术且响应全文不含 `jdbc:sqlite`（同时覆盖同步与异步执行路径）**。
3. **在 `oryxos-boot` 落地真实上下文冒烟测试 `WebSmokeIT`**：
   - `WebSmokeIT`（2 项，`@Tag("us5-http-api")`）：`@SpringBootTest(webEnvironment = RANDOM_PORT)` 起真实上下文与初始化临时工作区（零外部模型密钥、零外网），验证 `/api/v1/health`、`/api/v1/info`、`/api/v1/profiles`、`/api/v1/tools`、`/admin`→`/admin/`、`/v3/api-docs` 均真实可达，且 SQLite 建库、`StorageLifecycle`/`RuntimeGate` 就绪、`spring.threads.virtual.enabled=true` 生效。
4. **测试分组同步与第 26 节课件修订建议**：
   - 将新增 3 类共 11 项测试登记入 `tools/dev/test-groups.json` 的 `us5-http-api` 分组（15 → 26 项），同步更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`。
   - 交付 `specs/014-web-boundary-refactor/lesson-26-revision.md`，完整记录 A1~A5 保留偏差、真实代码定位、测试映射与剩余人工验收项。

技术决定见 [research.md](./research.md)，实体与测试映射见 [data-model.md](./data-model.md)，验证步骤见 [quickstart.md](./quickstart.md)。

## Technical Context

**Language/Version**: JDK 21 + Spring Boot 3.x（3.5.16）+ Spring AI Alibaba（动手前已跑 `./tools/dev/mvnw -B -o -pl oryxos-web,oryxos-boot dependency:tree` 确认锁定 BOM 里目标依赖存在）、SQLite + Spring Data JPA。凭证走环境变量占位，不落明文。SQLite 用手工建表脚本，不依赖 `hibernate.ddl-auto=update`（本节无表结构变更）。

**Primary Dependencies**:
- `oryxos-web`（compile）：`oryxos-core`、`spring-boot-starter-web:3.5.16`、`springdoc-openapi-starter-webmvc-ui:2.9.1`、`spring-boot-starter-validation:3.5.16`；（test 新增）：`spring-boot-starter-test:3.5.16`（父 POM 已托管，含 `MockMvc`、`@WebMvcTest`、`@MockitoBean`、JUnit 5、Hamcrest）。
- `oryxos-boot`（compile/test）：已聚合全部 8 个业务/基础模块及 `spring-boot-starter-test:3.5.16:test`。
- 零新增运行时依赖，零引入 BOM 外第三方库。

**Module Placement（按第 26 节与 TechnicalSolution §10）**:
- 既有 REST Controller / 异常处理 / 响应信封 / OpenAPI / `static/admin/` → `oryxos-web`（保持生产代码零破坏）
- 新增离线 MVC 切片 harness：`SessionApiControllerTest`、`GlobalExceptionHandlerTest` + 切片测试配置辅助类 → `oryxos-web`（包 `io.github.oryxlabs.oryxos.web`）
- 新增真实上下文冒烟测试：`WebSmokeIT` → `oryxos-boot`（包 `io.github.oryxlabs.oryxos.boot`）

**Testing Strategy（按课件“验收 harness”）**:
- 测试策略按课件“验收 harness”执行：`SessionApiControllerTest`、`GlobalExceptionHandlerTest`、`WebSmokeIT`（覆盖超 32KB 拒绝、400 参数校验、404 会话不存在、正常请求恰委托一次、全类异常状态码与统一信封、500 不泄漏 `jdbc:sqlite` 等内部异常细节、真实上下文核心端点/管理台/OpenAPI 与 SQLite 持久化装配可达），联动既有 `HttpApiContractTest`（14 项）、`PublishedOpenApiTest`（2 项）与 `AdminPageContractTest`（2 项）。
- 单测与离线冒烟默认跑，真实外部集成测试继续由既有 `@Tag("real-integration")` 在 CI 跳过；本节新增 11 项均为离线确定性测试，全部打 `@Tag("us5-http-api")` 并登记入 `tools/dev/test-groups.json`；实现完成的定义是 `./tools/dev/mvnw -B -ntp clean verify` 全绿。

**Constraints & Static Checks**:
- 避开 P3C/ASM 解析不了的 Java 18+ 语法形态（如增强 switch 的 `default ->` 写法），静态检查（Spotless + Checkstyle/P3C + SpotBugs + FindSecBugs + PMD + quality-baseline）是构建门禁。
- 全部测试方法名必须是英文，课件中文原文保留在 `@DisplayName` 中。
- 质量基线只减不增（对照 `013-lesson25-scheduler-boundary` 与 `origin/main` 零新增告警）。
- 全局不变量 H4 守点：不引入 Reactor / `CompletableFuture` / 自建线程池（测试仅复用已有 `HttpExecutionAdapter` 虚拟线程与 `CountDownLatch` 同步器），无明文密钥，`session_id` 仅由 `SessionManager` 内部生成。

## Constitution Check

*Initial check & post-design check:*

| 原则 | 检查点 | 结论 |
| --- | --- | --- |
| I 单机内核优先 | 保留单机 Web Service 与原生运行控制管理台，不做认证/RBAC/限流/SSE/WebSocket/Agent 写 API | 通过 |
| II ReAct 与工具执行统一掌控 | Controller 薄层经 `WebRuntimePort` 汇入统一 `AgentService` 入口，切片测试验证零夹带私货、恰调用一次 | 通过 |
| III 职责分离与契约连接 | `oryxos-web` 仅依赖 `oryxos-core` 接口契约，不反向依赖 `oryxos-storage` / `oryxos-boot`，无循环依赖 | 通过 |
| IV 工具操作受控与数据边界 | `GlobalExceptionHandlerTest` 强守 500 不泄漏 `jdbc:sqlite` 内幕且业务异常脱敏已登记凭据；保留默认回环/同源安全基线 | 通过 |
| V 分阶段审计与可恢复 | `WebSmokeIT` 验证真实 SQLite 持久化装配与 `StorageLifecycle`/`RuntimeGate` 就绪；`RECORDING_FAILURE` 映射为 `STORAGE_UNAVAILABLE`；不改表结构 | 通过 |
| VI 可演示可检查 | 新增 11 项离线确定性测试纳入 `us5-http-api` 门禁，剩余真模型/故障注入/200并发压测/浏览器目视明确列入人工项 | 通过 |
| VII 一致性 | 全部五项软门禁决策（A1~A5）均获维护者确认，保留偏差与代码映射完整沉淀至 `spec.md` 与 `lesson-26-revision.md` | 通过 |

## Project Structure

### Documentation (this feature)

```text
specs/014-web-boundary-refactor/
├── spec.md                         # 功能规格（含 A1~A5 已确认决策与保留偏差）
├── plan.md                         # 本文件
├── research.md                     # Phase 0 现状、依赖树、MockAsyncContext 与分组核查
├── data-model.md                   # Phase 1 信封/状态码映射、边界规则与 11 项 harness 映射
├── quickstart.md                   # Phase 1 验证命令与人工验收清单
├── checklists/requirements.md      # 规格质量检查清单
├── evidence/                       # 实施阶段基线与最终验证证据
├── lesson-26-revision.md           # 第 26 节课件修订建议与测试映射（FR-008）
└── tasks.md                        # 任务拆解（固定停点前供用户确认）
```

### Source Code (repository root)

```text
oryxos-web/pom.xml                                                           # 改：新增 <scope>test</scope> 的 spring-boot-starter-test
oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/
├── WebMvcSliceConfig.java                                                   # 新：oryxos-web 测试切片最小 @SpringBootConfiguration 配置与异步等待辅助
├── SessionApiControllerTest.java                                            # 新：第 26 节验收 harness（5 项，@WebMvcTest，@Tag("us5-http-api")）
└── GlobalExceptionHandlerTest.java                                          # 新：第 26 节验收 harness（4 项，@WebMvcTest，@Tag("us5-http-api")）

oryxos-boot/src/test/java/io/github/oryxlabs/oryxos/boot/
└── WebSmokeIT.java                                                          # 新：第 26 节验收 harness（2 项，@SpringBootTest，@Tag("us5-http-api")）

tools/dev/test-groups.json                                                   # 改：us5-http-api 登记新增 3 类 11 项（15 → 26 项）
tools/dev/README.md                                                          # 改：同步 us5-http-api 分组说明与用例计数（15 → 26 项）
specs/001-single-node-agent-runtime/verification.md                          # 改：同步 us5-http-api 分组说明
```

**Structure Decision**: 保持现有九模块结构、全部生产类、19 个 REST 端点、44 个 OpenAPI schema 与 `/admin/` 管理台零破坏；仅在 `oryxos-web/pom.xml` 增加测试作用域的 `spring-boot-starter-test`，落地 3 份课件命名的验收测试类与 1 个包内切片配置辅助类，并同步测试分组与第 26 节课件修订建议。

## 实施顺序与依赖

| 阶段 | 内容 | 依赖 | 退出条件 |
| --- | --- | --- | --- |
| S0 基线核查 | 记录 `oryxos-web`/`oryxos-boot` 离线依赖树、`us5-http-api` 现有基线（15 项）与 A1~A5 软门禁决策 | — | `evidence/baseline-snapshot.md` |
| S1 Web 测试基础设施 | 在 `oryxos-web/pom.xml` 添加 `spring-boot-starter-test`（test scope）并创建包内 `WebMvcSliceConfig` 切片辅助类 | S0 | `oryxos-web` 测试编译通过 |
| S2 MVC 切片验收 harness（US1 + US2） | 落地 `SessionApiControllerTest`（5 项）与 `GlobalExceptionHandlerTest`（4 项，含 500 不泄漏 `jdbc:sqlite` 核心回归） | S1 | `oryxos-web` 9 项切片测试全绿 |
| S3 真实上下文冒烟测试（US3） | 在 `oryxos-boot` 落地 `WebSmokeIT`（2 项），验证核心查询端点、`/admin/`、`/v3/api-docs`、虚拟线程与 SQLite 装配 | S0 | `oryxos-boot` `WebSmokeIT` 2 项全绿 |
| S4 分组同步与第 26 节课件修订建议 | 更新 `test-groups.json`、`tools/dev/README.md`、`verification.md` 与 `lesson-26-revision.md` | S2, S3 | `us5-http-api`（26 项）分组门禁零偏差全绿 |
| S5 全量门禁验收与 H4 复核 | 运行 `./tools/dev/mvnw -B -ntp clean verify`、`quality-baseline` 检查、前序 16~25 节全量回归与 H4 六条不变量核查 | S4 | 全绿，证据写入 `evidence/final-verification.md` |

## Complexity Tracking

无宪章违规项，无需例外豁免。
