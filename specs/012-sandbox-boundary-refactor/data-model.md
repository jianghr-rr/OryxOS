# Data Model & Contracts: Sandbox 模块契约与测试映射（第 24 节）

**Feature**: `012-sandbox-boundary-refactor` | **Date**: 2026-11-30

## 1. 核心契约定义（`io.github.oryxlabs.oryxos.tool.sandbox`）

### 1.1 `ActionType`（四值枚举）

| 枚举常量 | 语义 | 生产路由（`WhitelistSandbox`） | 轻量构造路由 |
| --- | --- | --- | --- |
| `FILE_READ` | 文件读取或列目录 | `filePolicy.authorize(target, false)` | `checkFilePath(target)` |
| `FILE_WRITE` | 文件写入或原子替换 | `filePolicy.authorize(target, true)` | `checkFilePath(target)` |
| `SHELL_COMMAND` | 执行外部命令或脚本 | `processPolicy.authorizeCommand(target)` | `checkShellCommand(target)` |
| `HTTP_REQUEST` | HTTP 请求或 Webhook 外发 | `httpPolicy.authorize(target)` | `checkHttpUrl(target)` |

### 1.2 `SandboxAction`（不可变记录）

```java
public record SandboxAction(ActionType type, String target)
```
- `type` 非空校验（`Objects.requireNonNull`）。
- `target` 允许传 `null`（交给 `Sandbox.enforce` 统一以 `SandboxViolationException` 拒绝，避免裸 NPE）。
- `toString()` 返回 `"SandboxAction[type=" + type + "]"`，防止 webhook URL token 等敏感目标误入日志。

### 1.3 `Sandbox`（函数式接口）

```java
@FunctionalInterface
public interface Sandbox {
  void enforce(SandboxAction action);
}
```
- 接口中立性核验：仅表达“约束一次动作”的意图，无任何白名单/容器/microVM 专属字段或方法；未来 `ContainerSandbox` / `KataMicroVmSandbox` 可直接实现该接口，上层四类工具调用代码零改动。

### 1.4 `SandboxViolationException`

```java
public class SandboxViolationException extends OryxError
```
- 固定错误码：`TARGET_DENIED`（与既有 `ToolExecutor` 及所有工具安全测试契约保持一致）。
- 异常消息必须脱敏且人类可读（不附带明文密钥或敏感配置值）。

### 1.5 `WhitelistSandbox`

- 对外仅实现 `public void enforce(SandboxAction action)`；所有校验细节方法（`checkFilePath`、`checkShellCommand`、`checkHttpUrl`、`matchesDomain`）全部 `private`。
- 构造一（生产收口）：`public WhitelistSandbox(FileAccessPolicy filePolicy, ProcessPolicy processPolicy, HttpTargetPolicy httpPolicy)`（任意缺失/为 `null` 的策略位对该类动作执行 fail-closed 拒绝）。
- 构造二（轻量白名单）：`public WhitelistSandbox(List<String> allowedPaths, List<String> allowedCommands, List<String> allowedDomains)`（`null` 或空列表均 fail-closed 全部拒绝）。

## 2. 四类工具接线点与兼容策略

| 工具类 | 注入字段 | 首行 `sandbox.enforce(...)` 动作 | 向后兼容构造 |
| --- | --- | --- | --- |
| `ReadFileTool` | `FileAccessPolicy` + `Sandbox` | `new SandboxAction(ActionType.FILE_READ, path)`（`authorize` & `execute`） | `ReadFileTool(FileAccessPolicy)` → 包装为 `WhitelistSandbox(policy, null, null)` |
| `WriteFileTool` | `FileAccessPolicy` + `Sandbox` | `new SandboxAction(ActionType.FILE_WRITE, path)`（`authorize` & `execute`） | `WriteFileTool(FileAccessPolicy)` → 包装为 `WhitelistSandbox(policy, null, null)` |
| `ListDirTool` | `FileAccessPolicy` + `Sandbox` | `new SandboxAction(ActionType.FILE_READ, path)`（`authorize` & `execute`） | `ListDirTool(FileAccessPolicy)` → 包装为 `WhitelistSandbox(policy, null, null)` |
| `ShellTool` | `ProcessPolicy` + `Sandbox` | `new SandboxAction(ActionType.SHELL_COMMAND, command)`（`authorize` & `execute`） | `ShellTool(ProcessPolicy)` → 包装为 `WhitelistSandbox(null, policy, null)` |
| `HttpGetTool` | `ControlledHttpClient` + `Sandbox` | `new SandboxAction(ActionType.HTTP_REQUEST, url)`（`authorize` & `execute`） | `HttpGetTool(ControlledHttpClient)` / `HttpGetTool(HttpTargetPolicy, ...)` → 安全包装 `http == null ? null : http.policy()` |
| `HttpPostTool` | `ControlledHttpClient` + `Sandbox` | `new SandboxAction(ActionType.HTTP_REQUEST, url)`（`authorize` & `execute`） | `HttpPostTool(ControlledHttpClient)` → 安全包装 `http == null ? null : http.policy()` |
| `WebhookNotifyAdapter` | `ControlledHttpClient` + `Sandbox` | `new SandboxAction(ActionType.HTTP_REQUEST, url)`（`authorize` & `send`） | `WebhookNotifyAdapter(ControlledHttpClient)` → 安全包装 `http == null ? null : http.policy()` |
| `NotifyTool` | `NotificationTargetResolver` + `NotifyChannelAdapter` + 可选 `Sandbox` | 若注入 `Sandbox` 且目标含 `url`，首行 `enforce(HTTP_REQUEST, url)`（`authorize` & `execute`） | `NotifyTool(resolver, adapter)` → 委托 `this(resolver, adapter, null)` |

## 3. 验收 Harness 测试类与方法映射

| 测试类 | 新增测试方法（英文名） | `@DisplayName`（对应课件守点） | 所属分组 |
| --- | --- | --- | --- |
| `WhitelistSandboxTest` | `filePath_allowsInsideRootAndRejectsOutsideRoot` | 文件路径：白名单内放行、白名单外与同前缀误导目录拒绝 | `us4-tools` |
| `WhitelistSandboxTest` | `relativePathTraversal_mustBeBlocked` | 相对路径穿越必须被拦 | `us4-tools` |
| `WhitelistSandboxTest` | `shellCommand_handlesAllowedRejectedLeadingWhitespaceAndCaseVariants` | Shell 命令：白名单内放行、白名单外拒绝、前导空格与大小写变体处理 | `us4-tools` |
| `WhitelistSandboxTest` | `wildcardDomain_cannotBeBypassedByLookalikeDomain` | 通配符域名_不能被形似域名绕过 | `us4-tools` |
| `WhitelistSandboxTest` | `emptyAllowlists_denyAllActionsFailClosed` | 白名单配置为空时全部动作默认拒绝（fail-closed） | `us4-tools` |
| `WhitelistSandboxTest` | `policyBackedSandbox_enforcesReadWriteSeparationAndAuditsViaToolExecutor` | 生产策略收口与 ToolExecutor 零改动复用失败审计 | `us4-tools` |
| `FileToolsTest` | `fileTools_sandboxDenialPreventsAnyFileIo` | 接线回归：FileTools 被 Sandbox 拦截时不发生真实文件 IO | `us4-tools` |
| `ShellToolsTest` | `shell_sandboxDenialPreventsProcessExecution` | 接线回归：ShellTool 被 Sandbox 拦截时不启动子进程 | `us4-tools` |
| `HttpToolsTest` | `httpTools_sandboxDenialPreventsAnyNetworkIo` | 接线回归：HttpTools 被 Sandbox 拦截时不发生真实网络请求 | `us4-tools` |
| `NotifyToolsTest` | `notify_sandboxDenialPreventsWebhookDelivery` | 接线回归：NotifyTools 被 Sandbox 拦截时不触发 webhook 发送 | `us4-tools` |
