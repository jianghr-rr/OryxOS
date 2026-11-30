# 第 24 节课件修订建议与边界对齐映射（Sandbox）

- **对应规格**: `specs/012-sandbox-boundary-refactor/spec.md`
- **对应课件**: `docs/第23节：Sandbox 原理解析、业界方案与 OryxOS 设计评审.md`、`docs/第24节：Sandbox 实现与代码讲解.md`
- **对应技术方案**: `docs/TechnicalSolution.md` §1.1（决策六）、§6.7、§6.8、§10
- **分支**: `012-lesson24-sandbox-boundary`

## 1. 保留的偏差与已确认决策

| # | 课件原写法 | 现行生产实现 | 真实代码定位 | 依据 |
| --- | --- | --- | --- | --- |
| 1 | `ActionType` 三值：`FILE_ACCESS`、`SHELL_EXEC`、`HTTP_REQUEST` | 四值枚举：`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST` | `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/ActionType.java` | 技术方案 §6.7 与维护者软门禁 #3 确认；天然对齐 `FileAccessPolicy` 的读写分离路径白名单，轻量构造中 `FILE_READ`/`FILE_WRITE` 同路由至 `checkFilePath` |
| 2 | `SandboxViolationException extends RuntimeException` | `SandboxViolationException extends OryxError`（固定错误码 `TARGET_DENIED`；移除 `OryxError` 的 `final` 修饰符） | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/error/OryxError.java`、`oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/SandboxViolationException.java` | 维护者软门禁 #4 确认；确保 `ToolExecutor` **零代码改动**即可在 `authorize` 阶段自动接住并落 `DENIED / TARGET_DENIED` 到 `tool_invocations`，同时兼容全仓既有 `assertThrows(OryxError.class, ...)` 测试 |
| 3 | 在 `application.yaml` 配置 `file.allowed_paths` / `shell.allowed_commands` / `http.allowed_domains`，并在 `oryxos-tool` 新增三个 Spring Boot `@ConfigurationProperties` | 权威配置保持工作区 `runtime.yaml`（`tools.file.allowed_read_paths`/`allowed_write_paths`、`tools.shell.allowed_commands`/`allowed_script_paths`、`tools.http.allowed_targets`），`oryxos-tool` 不引入 `spring-boot` 依赖；`WhitelistSandbox` 提供生产三策略收口构造与轻量纯白名单构造；空白名单配置为 fail-closed（什么都不允许） | `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/WhitelistSandbox.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/ToolConfiguration.java`、`examples/runtime.example.yaml` | 宪章 v1.0.0、spec 001~011 与维护者软门禁 #2/#6 确认；零新增依赖 |
| 4 | 四个带 `@Tool` 注解的聚合类（`FileTools` / `ShellTools` / `HttpTools` / `NotifyTools`） | 八个独立生产实现类（`ReadFileTool`、`WriteFileTool`、`ListDirTool`、`ShellTool`、`HttpGetTool`、`HttpPostTool`、`WebhookNotifyAdapter`、`NotifyTool`）全部支持注入 `Sandbox` 并在授权/执行首行调用 `sandbox.enforce(...)`，保留原单参构造兼容既有测试 | `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/{file,shell,http,notify}/` | 宪章 II（禁止 Spring AI 自动工具执行）与 spec 001/009/010 |
| 5 | `switch (action.type()) { case ... -> ... }` 增强语法与 Mockito `verify(executor, never())` / 中文测试方法名 | `WhitelistSandbox.enforce` 采用传统 `switch` 避开 P3C/ASM 语法限制；测试零 Mockito 依赖（用真实临时文件、脚本标记文件、回环 `HttpServer` 请求计数与事件录制替身证明零 IO）；全部测试方法名使用英文并由 `@DisplayName` 保留课件中文原文 | `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/WhitelistSandbox.java`、`oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/sandbox/WhitelistSandboxTest.java` | `oryxos-lesson-dev` 语法禁区与命名规范、零新增依赖 |

## 2. 验收 Harness 测试映射（全数归入 `us4-tools` 分组）

| 课件验收点 | 实际测试类与英文方法名 | `@DisplayName` |
| --- | --- | --- |
| 文件路径：白名单内放行 / 白名单外拒绝 | `WhitelistSandboxTest#filePath_allowsInsideRootAndRejectsOutsideRoot` | 文件路径：白名单内放行、白名单外与同前缀误导目录拒绝 |
| 相对路径穿越（`..` 爬出白名单目录）被拦 | `WhitelistSandboxTest#relativePathTraversal_mustBeBlocked` | 相对路径穿越必须被拦 |
| Shell 命令：白名单内放行 / 白名单外拒绝 / 首 token 前导空格、大小写变体 | `WhitelistSandboxTest#shellCommand_handlesAllowedRejectedLeadingWhitespaceAndCaseVariants` | Shell 命令：白名单内放行、白名单外拒绝、前导空格与大小写变体处理 |
| HTTP 域名：精确匹配放行 / 拒绝 / `*.example.com` 不命中 `evil-example.com` | `WhitelistSandboxTest#wildcardDomain_cannotBeBypassedByLookalikeDomain` | 通配符域名_不能被形似域名绕过 |
| 配置边界：白名单为空 = 什么都不允许 | `WhitelistSandboxTest#emptyAllowlists_denyAllActionsFailClosed` | 白名单配置为空时全部动作默认拒绝（fail-closed） |
| 失败路径复用 `ToolExecutor` 既有审计 | `WhitelistSandboxTest#policyBackedSandbox_enforcesReadWriteSeparationAndAuditsViaToolExecutor` | 生产策略收口与 ToolExecutor 零改动复用失败审计 |
| 接线回归：`FileTools` 被拦且零 IO | `FileToolsTest#fileTools_sandboxDenialPreventsAnyFileIo` | 接线回归：FileTools 被 Sandbox 拦截时不发生真实文件 IO |
| 接线回归：`ShellTools` 被拦且零 IO | `ShellToolsTest#shell_sandboxDenialPreventsProcessExecution` | 接线回归：ShellTool 被 Sandbox 拦截时不启动子进程 |
| 接线回归：`HttpTools` 被拦且零 IO | `HttpToolsTest#httpTools_sandboxDenialPreventsAnyNetworkIo` | 接线回归：HttpTools 被 Sandbox 拦截时不发生真实网络请求 |
| 接线回归：`NotifyTools` 被拦且零 IO | `NotifyToolsTest#notify_sandboxDenialPreventsWebhookDelivery` | 接线回归：NotifyTools 被 Sandbox 拦截时不触发 webhook 发送 |

## 3. 剩余人工确认项（对应课件“五、做完怎么验”）

1. **真实链路集成验证**：在私有工作区配置只允许单一命令的 `runtime.yaml`，使用真实 LLM 触发白名单外命令调用，核查响应失败信息可读且 `oryxos.db` 的 `tool_invocations` 出现 `status='DENIED'`、`error_code='TARGET_DENIED'` 记录。
2. **接口中立性自查（思维练习）**：审视 `Sandbox.enforce(SandboxAction)` 与 `SandboxAction(ActionType, String)` 签名——未来新增 `KataMicroVmSandbox` 或 `ContainerSandbox` 实现时是否需要修改接口或四个工具的调用代码（结论：不需要）。
