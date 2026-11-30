# Baseline Snapshot: Sandbox 边界对齐与验收 harness（第 23/24 节）

- **Branch**: `012-lesson24-sandbox-boundary`（切自 `origin/main` `f42f368`，已合入 PR #14 / spec 011）
- **Date**: 2026-11-30
- **JDK**: `openjdk version "21.0.13" 2026-10-20 LTS` (`/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home`)

## 1. `oryxos-tool` 离线依赖树核查（`./tools/dev/mvnw -B -o -pl oryxos-tool dependency:tree`）

- `org.apache.httpcomponents.client5:httpclient5:5.6.5`
- `io.github.oryx-labs:oryxos-core:1.0.0-SNAPSHOT`
- `io.modelcontextprotocol.sdk:mcp:0.18.3`
- `org.springframework.ai:spring-ai-model:1.1.8`
- `com.networknt:json-schema-validator:1.5.9`
- `org.junit.jupiter:junit-jupiter:5.12.2`（test）
- 确认无 `spring-boot` / Mockito 依赖；本节零新增第三方依赖。

## 2. `us4-tools` 分组基线（`tools/dev/test-groups.json`）

- 现有必跑登记数：53 项（含 `ToolsContractTest` 7、`NotifyContractTest` 4、`WebhookNotifyAdapterTest` 4、`NotifyToolsTest` 4、`McpContractTest` 5、`OryxToolContractTest` 10、`ToolRegistryTest` 3、`FileToolsTest` 2、`ShellToolsTest` 2、`HttpToolsTest` 3、`McpClientServiceTest` 2、`McpToolAdapterTest` 2、`ToolIntegrationTest` 4、`AgentCatalogContractTest` 1）。
- 预计本节新增 10 项（`WhitelistSandboxTest` 6 项 + 四类工具零 IO 回归各 1 项），变更后 `us4-tools` 共 63 项。

## 3. 前序代码与软门禁确认

- 前序第 16、17、18、19、20、22 节核心类均已存在。
- 三项软门禁决策已获维护者明确确认：
  1. `ActionType` 采用 `TechnicalSolution.md` §6.7 四值：`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`。
  2. 移除 `OryxError` 的 `final`，令 `SandboxViolationException extends OryxError`（固定 `TARGET_DENIED`），`ToolExecutor` 零改动复用审计。
  3. 权威配置保持工作区 `runtime.yaml`，零新增依赖，不新增 `@ConfigurationProperties`。
