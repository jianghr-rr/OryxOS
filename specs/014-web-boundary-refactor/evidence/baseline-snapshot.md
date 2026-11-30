# Baseline Snapshot: Web Service 边界对齐与验收 harness（第 26 节）

- **Branch**: `014-lesson26-web-boundary`（切自包含第 16~25 节交付物的 `013-lesson25-scheduler-boundary` `e1ea17b`）
- **Date**: 2026-11-30
- **JDK**: `openjdk version "21.0.13" 2026-10-20 LTS` (`/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home`)

## 1. 离线依赖树核查（`./tools/dev/mvnw -B -o -pl oryxos-web,oryxos-boot dependency:tree`）

- `oryxos-web`（compile）：`io.github.oryx-labs:oryxos-core:1.0.0-SNAPSHOT`、`org.springframework.boot:spring-boot-starter-web:3.5.16`、`org.springdoc:springdoc-openapi-starter-webmvc-ui:2.9.1`、`org.springframework.boot:spring-boot-starter-validation:3.5.16`；当前无 `spring-boot-starter-test`。
- `oryxos-boot`（compile/test）：已聚合全部 8 模块，并已有 `org.springframework.boot:spring-boot-starter-test:3.5.16:test`（由父 POM `spring-boot-starter-parent:3.5.16` 托管且已离线缓存）。
- 结论：仅按 A4 在 `oryxos-web/pom.xml` 增加父 POM 托管的 `<scope>test</scope>` `spring-boot-starter-test`，零新增运行时依赖、零引入 BOM 外第三方库。

## 2. `us5-http-api` 分组基线（`tools/dev/test-groups.json`）

- 现有必跑登记数：15 项（`oryxos-boot` `HttpApiContractTest` 14 项 + `oryxos-core` `DeadlineRaceTest` 1 项）。
- 预计本节新增 11 项（`oryxos-web` `SessionApiControllerTest` 5 项、`oryxos-web` `GlobalExceptionHandlerTest` 4 项、`oryxos-boot` `WebSmokeIT` 2 项），变更后 `us5-http-api` 共 26 项；`us5-http`、`us5-published-contract`、`us5-admin` 分组登记保持不变。

## 3. 前序代码与软门禁确认（A1~A5）

- 前序第 16、17、18、19、20、22、24、25 节核心交付物在当前分支均已存在。
- 五项软门禁决策已获维护者明确确认：
  - **A1**：保留 `ApiExceptionHandler` + 五字段 `ApiResponse` + 现行状态码（413 超 32KB / 400 空输入 / 404 / 503 / 504 / 500 固定脱敏文案），不另建 `ErrorBody` 或 `GlobalExceptionHandler` 生产重复类型；在 `GlobalExceptionHandlerTest` 原样落地“500 绝不泄漏 `jdbc:sqlite`”核心回归。
  - **A2**：保留现行 7 个业务 Controller + `AdminController`（19 端点、44 schema 零差异）、`X-Oryx-User-Id` 操作者标识及回环 `127.0.0.1:8080`、同源关闭 CORS 安全基线。
  - **A3**：保留现行 `/admin/` 原生 HTML + ES Module 静态管理台及 `AdminPageContractTest`/`AdminBrowserProbe` 契约不动。
  - **A4**：在 `oryxos-web/pom.xml` 添加 `<scope>test</scope>` `spring-boot-starter-test`，在 `oryxos-web` 落地 `@WebMvcTest` 切片 `SessionApiControllerTest` + `GlobalExceptionHandlerTest`，在 `oryxos-boot` 落地 `@SpringBootTest` `WebSmokeIT`，统一纳入 `us5-http-api`。
  - **A5**：从 `013-lesson25-scheduler-boundary` 切出 `014-lesson26-web-boundary`（规格目录 `014-web-boundary-refactor`），保留工作区已有未提交文件不动。
