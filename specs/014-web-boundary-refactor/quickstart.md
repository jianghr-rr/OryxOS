# Quickstart Validation Guide: Web Service 边界对齐与验收 harness（第 26 节）

**Feature**: `014-web-boundary-refactor`  
**Branch**: `014-lesson26-web-boundary`

## 前置条件

在当前终端选择已有 JDK 21（不改全局环境）：

```bash
export ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home
```

## 1. 只跑第 26 节新增切片单测（秒级离线）

```bash
./tools/dev/mvnw -B -ntp -pl oryxos-web test -Dtest=SessionApiControllerTest,GlobalExceptionHandlerTest
```

预期：`SessionApiControllerTest`（5 项）+ `GlobalExceptionHandlerTest`（4 项）共 9 项全绿，无需数据库与模型。

## 2. 只跑第 26 节真实上下文冒烟测试

```bash
./tools/dev/mvnw -B -ntp -pl oryxos-boot test -Dtest=WebSmokeIT
```

预期：`WebSmokeIT`（2 项）全绿，验证真实 Spring Boot 上下文、SQLite/JPA 装配、虚拟线程、核心只读端点、`/admin/` 与 `/v3/api-docs`。

## 3. 跑 `us5-http-api` 完整测试分组（含门禁计数核对）

```bash
./tools/dev/mvnw -B -ntp test -Dgroups=us5-http-api
```

预期：`us5-http-api` 全部 26 项（原有 15 项 + 新增 11 项）全绿，测试报告门禁零偏差。

## 4. 跑 OpenAPI 与管理台回归

```bash
./tools/dev/mvnw -B -ntp test -Dgroups=us5-published-contract,us5-admin
```

预期：`PublishedOpenApiTest`（19 操作 / 44 schema 零差异）与 `AdminPageContractTest` 全绿。

## 5. 全量工程门禁与质量基线核查

```bash
./tools/dev/mvnw -B -ntp clean verify
./tools/dev/quality-baseline --check-shrink 013-lesson25-scheduler-boundary
```

预期：全部 9 模块编译、测试、Spotless、Checkstyle/P3C、SpotBugs、FindSecBugs、PMD 全绿，质量基线零新增告警。

## 6. 剩余人工确认项（对应课件“五、怎么用，做完怎么验”）

1. **真实模型端到端 curl 链路**：配置真实 Provider 后执行 `oryxos serve`，通过 curl 完整走通建会话、发消息、查历史、归档、无状态 invoke 及只读查询端点，核查 SQLite 中 `sessions`、`llm_calls`、`tool_invocations` 有账。
2. **CLI 与 Web 共享存储**：先用 `oryxos chat` 对话，再通过 `GET /api/v1/sessions/{id}` 查到同一会话历史。
3. **真实故障注入**：断掉真实 Provider 拿到 503，构造真实超过 60 秒调用拿到 504。
4. **虚拟线程并发压测**：对无状态 invoke 执行高并发压测（如 200 并发），确认虚拟线程扛得住且审计无漏账。
5. **浏览器目视验收**：打开 `http://127.0.0.1:8080/admin/` 与 `http://127.0.0.1:8080/swagger-ui.html`，确认管理台渲染真实数据、OpenAPI 文档齐全。
