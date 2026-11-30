# Final Verification Evidence: Sandbox 边界对齐与验收 harness（第 23/24 节）

- **Branch**: `012-lesson24-sandbox-boundary`（基点 `origin/main` `f42f368`）
- **Date**: 2026-11-30
- **Spec / Plan / Tasks**: `specs/012-sandbox-boundary-refactor/{spec,plan,tasks}.md`

## 证据 1：`mvn clean verify` 全绿（含格式、规约与安全门禁）

- 命令：`ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -ntp clean verify`
- 结果：**BUILD SUCCESS**（退出码 0，耗时 10m49s）
  - 全部 9 个业务模块（`core`、`provider`、`storage`、`memory`、`tool`、`channel-cli`、`web`、`cli`、`boot`）编译、Spotless、Checkstyle/P3C（0 violations）、PMD（0 new）、SpotBugs/FindSecBugs（0 new）全部通过。
  - `Test evidence PASS: 415 required cases; run 4bac48b7-e33c-4959-b09f-627c08ad1d19`
  - `Quality gate PASS: 444 baseline entries, 4034 report-only findings`
- 质量基线缩减检查：`./tools/dev/quality-baseline --check-shrink origin/main` → `Baseline did not grow against origin/main: 444 entries`（退出码 0）。
- `us4-tools` 分组定向门禁：`./tools/dev/mvnw -B -ntp test -Dgroups=us4-tools` → `Test evidence PASS: 63 required cases; run ae466891-b046-4052-b304-4c5ab81771ae`。

## 证据 2：验收 Harness 测试类存在且关键回归逐项对号

| 测试类 | 方法（英文名） | `@DisplayName` | 状态 |
| --- | --- | --- | --- |
| `WhitelistSandboxTest` | `filePath_allowsInsideRootAndRejectsOutsideRoot` | 文件路径：白名单内放行、白名单外与同前缀误导目录拒绝 | PASS |
| `WhitelistSandboxTest` | `relativePathTraversal_mustBeBlocked` | 相对路径穿越必须被拦 | PASS |
| `WhitelistSandboxTest` | `shellCommand_handlesAllowedRejectedLeadingWhitespaceAndCaseVariants` | Shell 命令：白名单内放行、白名单外拒绝、前导空格与大小写变体处理 | PASS |
| `WhitelistSandboxTest` | `wildcardDomain_cannotBeBypassedByLookalikeDomain` | 通配符域名_不能被形似域名绕过 | PASS |
| `WhitelistSandboxTest` | `emptyAllowlists_denyAllActionsFailClosed` | 白名单配置为空时全部动作默认拒绝（fail-closed） | PASS |
| `WhitelistSandboxTest` | `policyBackedSandbox_enforcesReadWriteSeparationAndAuditsViaToolExecutor` | 生产策略收口与 ToolExecutor 零改动复用失败审计 | PASS |
| `FileToolsTest` | `fileTools_sandboxDenialPreventsAnyFileIo` | 接线回归：FileTools 被 Sandbox 拦截时不发生真实文件 IO | PASS |
| `ShellToolsTest` | `shell_sandboxDenialPreventsProcessExecution` | 接线回归：ShellTool 被 Sandbox 拦截时不启动子进程 | PASS |
| `HttpToolsTest` | `httpTools_sandboxDenialPreventsAnyNetworkIo` | 接线回归：HttpTools 被 Sandbox 拦截时不发生真实网络请求 | PASS |
| `NotifyToolsTest` | `notify_sandboxDenialPreventsWebhookDelivery` | 接线回归：NotifyTools 被 Sandbox 拦截时不触发 webhook 发送 | PASS |

## 证据 3：“本节交付物”存在性核对

- 代码（`oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/`）：`Sandbox.java`、`SandboxAction.java`、`ActionType.java`、`SandboxViolationException.java`、`WhitelistSandbox.java` 全部存在且非空；`oryxos-core/.../OryxError.java` 已按软门禁确认移除 `final`；三个 `@ConfigurationProperties` 按确认偏差不新增，配置权威源保持工作区 `runtime.yaml`。
- 测试：`WhitelistSandboxTest.java`（6 项）及 `FileToolsTest` / `ShellToolsTest` / `HttpToolsTest` / `NotifyToolsTest` 拦截回归用例全部存在并登记入 `tools/dev/test-groups.json`（`us4-tools` 53 → 63）。
- 配置文档：`examples/runtime.example.yaml` 已写明“白名单为空 = 什么都不允许（fail-closed）”与“应用层白名单仅劝阻、非强隔离”。
- 改造点：`grep -rn "sandbox\.enforce" oryxos-tool/src/main/java/` 命中全部 8 个文件（`ReadFileTool`、`WriteFileTool`、`ListDirTool`、`ShellTool`、`HttpGetTool`、`HttpPostTool`、`WebhookNotifyAdapter`、`NotifyTool`）共 15 处；`ToolConfiguration.java` 注入统一 `Sandbox` Bean；`ToolExecutor.java` 变更行数为 0。

## 证据 4：前序节全部测试回归绿

- 本次全量 `clean verify` 共验证 415 项必跑登记用例（覆盖 F0 基础、`us1-contract`、`us2-loop`、`deadline-boundary`、`us3-memory`、`us4-tools`、`storage-faults`、`restart-recovery`、`us5-schedules`、`us5-http-api`、`us5-cli`、`us5-admin`、`us5-process`、`us5-published-contract`、`us5-http`、`us5-cli-process`、`kernel-local`、`kernel-soak-harness` 等全部本地回归组），0 失败、0 错误、0 跳过。

## 证据 5：H4 六条全局不变量核查

1. **涉外 IO 首行过 `Sandbox.enforce`**：`ReadFileTool`、`WriteFileTool`、`ListDirTool`、`ShellTool`、`HttpGetTool`、`HttpPostTool`、`WebhookNotifyAdapter`、`NotifyTool` 的 `authorize` 与 `execute`/`send` 首行全部过 `sandbox.enforce(...)`（通过）。
2. **LLM 与工具调用成败落审计**：`SandboxViolationException extends OryxError("TARGET_DENIED")` 自动被未修改的 `ToolExecutor` 接住并落 `DENIED` 审计记录，且 `WhitelistSandboxTest` 与 `NotifyToolsTest` 已实测验证（通过）。
3. **无明文密钥**：`grep` 检视全仓改动源码与配置模板无明文 API key，`SandboxAction.toString()` 屏蔽 `target` 防止 webhook URL token 泄露（通过）。
4. **`session_id` 只在 `SessionManager` 内拼接**：本节未触碰 `SessionManager` 或任何会话 ID 生成逻辑（通过）。
5. **无 Reactor / `CompletableFuture` / 自建线程池**：`oryxos-tool/.../sandbox/` 全程纯同步实现，零异步框架或自建线程池（通过）。
6. **无 Spring AI 自动工具执行路径**：全仓无 `ToolCallingManager` 或 `internalToolExecutionEnabled(true)`，工具继续全部由 `ToolExecutor` 调度（通过）。

## 证据 6：剩余人工验收项（等用户人工过）

1. **真实链路集成验证**：在私有工作区配置只允许单一命令的 `runtime.yaml`，使用真实 LLM 触发白名单外命令调用，核查返回错误原因可读且 `oryxos.db` 的 `tool_invocations` 出现 `status='DENIED'`、`error_code='TARGET_DENIED'` 记录。
2. **接口中立性自查（思维练习）**：审视 `Sandbox.enforce(SandboxAction)` 签名——未来新增 `KataMicroVmSandbox` 实现是否无需修改接口或四类工具代码。
