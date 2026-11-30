# Research: Sandbox 接口先行、白名单实现与工具接线（第 23/24 节）

**Feature**: `012-sandbox-boundary-refactor` | **Date**: 2026-11-30

## 1. 现状代码与依赖树核查

通过 `./tools/dev/mvnw -B -o -pl oryxos-tool dependency:tree` 实测确认：
- `oryxos-tool` 直接依赖 `httpclient5:5.6.5`、`oryxos-core`、`mcp:0.18.3`、`spring-ai-model:1.1.8`、`json-schema-validator:1.5.9`，测试依赖 `junit-jupiter:5.12.2`。
- `oryxos-tool` **不包含** `spring-boot` / `spring-boot-autoconfigure`（无 `@ConfigurationProperties` 绑定基础设施），也**不包含** Mockito。本节零新增依赖。

既有工具安全边界核查：
- 文件：`FileAccessPolicy`（读写目录分离、工作区边界、受保护控制文件黑名单、符号链接逐级检查），由 `ReadFileTool`、`WriteFileTool`、`ListDirTool` 直接持有。
- Shell：`ProcessPolicy`（绝对路径命令白名单、解释器参数与脚本目录白名单、工作目录检查、最小受控环境变量与超时），由 `ShellTool` 直接持有。
- HTTP：`HttpTargetPolicy`（`scheme + host + port` 白名单、点号边界 `*.` 匹配、禁止 userinfo/fragment）与 `ControlledHttpClient`（最多 3 跳且逐跳重校验重定向），由 `HttpGetTool`、`HttpPostTool`、`WebhookNotifyAdapter` 持有。
- 审计：`ToolExecutor`（`oryxos-core`）在 `registry.authorize(...)` 外层捕获 `OryxError`，除 `INVALID_ARGUMENTS` 外统一落 `ToolResult.Outcome.DENIED` 与 `errorCode = e.code()`，并写入 `tool_invocations`，且对 `DENIED` / `TARGET_DENIED` 零重试。
- 夹具兼容：`OryxToolContractTest` 与 `ToolRegistryTest` 中存在 `new ReadFileTool(null)`、`new HttpGetTool((ControlledHttpClient) null)` 等只测描述符的 `null` 入参构造调用，兼容性单参构造必须做空值安全防护。

## 2. 关键技术决定与依据

### 决定 1：`ActionType` 采用四值枚举（`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`）
- **原因**：课件第 24 节为三值（`FILE_ACCESS`/`SHELL_EXEC`/`HTTP_REQUEST`），与 `docs/TechnicalSolution.md` §6.7 及 `CLAUDE.md` 冲突；且现行 `runtime.yaml` 与 `FileAccessPolicy` 已经实现文件读写路径分离。采用四值既严格对齐技术方案 §6.7，又能无损承接生产级读写分离白名单，同时在轻量构造中将 `FILE_READ`/`FILE_WRITE` 同路由到 `checkFilePath`。
- **用户确认**：开工软门禁 #3 已获明确确认。

### 决定 2：`SandboxViolationException extends OryxError`（固定 `TARGET_DENIED`）
- **原因**：`OryxError` 原为 `final`，若 `SandboxViolationException` 仅继承 `RuntimeException`，`ToolExecutor.authorize(...)` 的 `catch (OryxError)` 无法接住它，要么改 `ToolExecutor`（违背课件“不改 `ToolExecutor`”要求），要么在每个工具内转抛 `OryxError`（导致直接测工具时收不到 `SandboxViolationException`）。移除 `OryxError` 的 `final` 修饰符后，`SandboxViolationException` 同时是 `SandboxViolationException` 与 `OryxError`，`ToolExecutor` 一行不改即可落 `DENIED / TARGET_DENIED` 审计，且全仓既有测试零改动兼容。
- **用户确认**：开工软门禁 #4 已获明确确认。

### 决定 3：配置权威源保持 `runtime.yaml`，`WhitelistSandbox` 双构造设计
- **原因**：宪章 v1.0.0 与 spec 001~011 已锁定工作区 `runtime.yaml` 为白名单权威配置源，且 `oryxos-tool` 不依赖 `spring-boot`。
- **设计**：
  1. 生产构造 `WhitelistSandbox(FileAccessPolicy, ProcessPolicy, HttpTargetPolicy)` 收口现有全部强安全策略，保证生产运行时读写分离、控制文件、符号链接、脚本路径、scheme+host+port 零降级；策略抛出 `OryxError` 时在 `WhitelistSandbox` 内包装/转为 `SandboxViolationException`（保留脱敏消息与 `TARGET_DENIED`）。
  2. 轻量构造 `WhitelistSandbox(List<String> allowedPaths, List<String> allowedCommands, List<String> allowedDomains)` 实现纯粹的目录根/首 token/域名模式校验，直接服务 `WhitelistSandboxTest` 及教学演示；任何列表为 `null` 或空集合一律 fail-closed（全部拒绝）。
- **用户确认**：开工软门禁 #2/#6 已获明确确认。

### 决定 4：防绕过细节与静态门禁约束
- **路径穿越与同前缀误导**：`Path.of(rawPath).toAbsolutePath().normalize()` 后使用 `Path.startsWith(Path)`（按路径段而非字符前缀比对），同时拦下 `/workspace/../../outside/secret.txt` 与 `/workspace-evil/a.txt`。
- **Shell 首 token**：对输入先判 null/blank，再 `command.trim().split("\\s+")[0]`，保持精确大小写敏感比对（`"  ls -la"` → `"ls"` 放行，`"LS -la"` → `"LS"` 拒绝）。
- **HTTP 通配符边界**：先解析 `URI`，校验 scheme 为 `http`/`https` 且 host 非空，将 host 与模式均转为 `Locale.ROOT` 小写并去除尾点；对 `*.domain` 使用 `String suffix = pattern.substring(1)`（即 `.domain`），要求 `host.endsWith(suffix) && host.length() > suffix.length()`，放行 `api.example.com`，拒绝 `evil-example.com` 与裸域 `example.com`。
- **静态门禁规避**：`WhitelistSandbox.enforce` 使用传统 `switch (...) { case ...: ...; break; default: ... }`，避开 P3C/ASM 对增强 switch 箭头语法的解析缺陷；集合字段全部防御性拷贝，避免 SpotBugs `EI_EXPOSE_REP2`。
