# Implementation Plan: Sandbox 接口先行、白名单实现与工具接线（对齐第 23/24 节课件与技术方案）

**Branch**: `012-lesson24-sandbox-boundary` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/012-sandbox-boundary-refactor/spec.md`

## Summary

第 23/24 节的 Sandbox 模块在现有仓库中已有分散的工具级策略类（`FileAccessPolicy`、`ProcessPolicy`、`HttpTargetPolicy`），但尚未建立第 23 节确立的“意图导向统一接口墙”（`Sandbox`、`SandboxAction`、`ActionType`、`SandboxViolationException`）与核心阶段唯一实现 `WhitelistSandbox`，四个涉外工具也尚未收口到统一的 `sandbox.enforce(...)` 入口，且缺少课件验收 harness 指定的 `WhitelistSandboxTest` 及四类工具零 IO 沙箱拦截回归用例。

沿用 005/006/008/009/010/011 的边界对齐模式与开工软门禁已确认的三项决策，本次以**安全基线零降级、源码向后兼容、`ToolExecutor` 零改动**的方式完成五件事：

1. **建立 Sandbox 抽象墙与异常衔接（接口先行）**：
   - 在 `oryxos-core` 的 `OryxError` 移除 `final` 修饰符（已确认软门禁 #4），使 `SandboxViolationException` 可继承 `OryxError` 并固定错误码 `TARGET_DENIED`，让 `ToolExecutor` 零改动即可在授权阶段自动捕获、拒绝（零重试）并落 `tool_invocations` 审计。
   - 在 `oryxos-tool` 的 `io.github.oryxlabs.oryxos.tool.sandbox` 新增 `ActionType`（四值：`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`）、`SandboxAction(ActionType type, String target)`（`toString()` 不回显敏感 `target`）、`Sandbox`（单方法 `void enforce(SandboxAction action)`）与 `SandboxViolationException`。
2. **落地核心阶段唯一实现 `WhitelistSandbox`**：
   - 在 `io.github.oryxlabs.oryxos.tool.sandbox.WhitelistSandbox` 实现 `Sandbox`，所有具体校验方法（`checkFilePath`、`checkShellCommand`、`checkHttpUrl`）保持 `private`，对外只暴露 `enforce(SandboxAction)`。
   - 提供两种无歧义构造形态：① 生产构造 `WhitelistSandbox(FileAccessPolicy, ProcessPolicy, HttpTargetPolicy)` 收口工作区 `runtime.yaml` 驱动的既有强安全策略（读写分离、控制文件保护、符号链接检查、绝对命令与脚本目录白名单、HTTP scheme+host+port 校验），并将策略拒绝统一抛出为 `SandboxViolationException`；② 轻量构造 `WhitelistSandbox(List<String> allowedPaths, List<String> allowedCommands, List<String> allowedDomains)` 支撑独立单测与绕过回归（路径标准化防 `..` 穿越与路径段前缀绕过、命令首 token 处理前导空格与大小写变体、`*.domain` 点号边界匹配拒绝 `evil-example.com` 与裸域、空白名单默认全部拒绝）。
3. **四类涉外工具首行接线 + 装配层统一注入**：
   - `ReadFileTool` / `WriteFileTool` / `ListDirTool`、`ShellTool`、`HttpGetTool` / `HttpPostTool`、`WebhookNotifyAdapter` / `NotifyTool` 全部支持注入 `Sandbox` 并在授权/执行入口首行调用 `sandbox.enforce(...)`；同时保留既有单参构造（兼容 `null` 夹具入参），确保既有全仓测试零改动通过。
   - `ProcessPolicy` 补充只读命令白名单校验方法 `authorizeCommand(String)` 供 `WhitelistSandbox` 复用；`ControlledHttpClient` 暴露只读 `policy()` 供单参兼容构造包装；`oryxos-boot` 的 `ToolConfiguration` 声明统一 `Sandbox` Bean 并注入上述全部涉外工具。
4. **落地验收 harness 与 `us4-tools` 分组同步**：
   - 在 `oryxos-tool` 新增 `WhitelistSandboxTest`（`@Tag("us4-tools")`），原样落地相对路径穿越与通配符形似域名绕过两条核心回归测试，完整覆盖三类允许/拒绝/绕过、空白名单全拒绝、生产三策略收口及 `ToolExecutor` 审计复用。
   - 在 `FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest` 分别补齐经 `Sandbox.enforce(...)` 拦截且真实文件/进程/网络 IO 次数为 0 的回归用例。
   - 同步 `tools/dev/test-groups.json`（`us4-tools` 分组）、`tools/dev/README.md`、`specs/001-single-node-agent-runtime/verification.md` 与 `examples/runtime.example.yaml`（明确写出“白名单为空 = 全部拒绝”与“劝阻级非强隔离”边界说明）。
5. **沉淀第 24 节课件修订建议与收尾证据**：
   - 交付 `specs/012-sandbox-boundary-refactor/lesson-24-revision.md`，逐项记录保留偏差、真实代码定位、测试映射与剩余人工验收项。

技术决定见 [research.md](./research.md)，接口契约与测试映射见 [data-model.md](./data-model.md)，验证步骤见 [quickstart.md](./quickstart.md)。

## Technical Context

**Language/Version**: JDK 21 + Spring Boot 3.5.16 + Spring AI Alibaba（动手前已跑 `./tools/dev/mvnw -B -o -pl oryxos-tool dependency:tree` 确认锁定 BOM 与本地依赖树，无新增依赖）、SQLite + Spring Data JPA。凭证走环境变量占位，不落明文。SQLite 使用手工建表脚本，不依赖 `hibernate.ddl-auto=update`（本节无表结构变更）。

**Primary Dependencies**: `oryxos-tool` 锁定使用 `oryxos-core`、`httpclient5:5.6.5`、`mcp:0.18.3`、`spring-ai-model:1.1.8`、`json-schema-validator:1.5.9`、`junit-jupiter:5.12.2`。不引入 `spring-boot`、不引入 Mockito、不新增或升级任何第三方依赖。

**Module Placement（按第 24 节与 TechnicalSolution §10）**:
- `Sandbox`、`SandboxAction`、`ActionType`、`SandboxViolationException`、`WhitelistSandbox` → `oryxos-tool`（包 `io.github.oryxlabs.oryxos.tool.sandbox`）
- 改造点：`ReadFileTool` / `WriteFileTool` / `ListDirTool`（`tool.file`）、`ShellTool` / `ProcessPolicy`（`tool.shell`）、`HttpGetTool` / `HttpPostTool` / `ControlledHttpClient`（`tool.http`）、`WebhookNotifyAdapter` / `NotifyTool`（`tool.notify`）→ `oryxos-tool`
- 异常继承衔接：`OryxError`（仅移除 `final`）→ `oryxos-core`（已获用户软门禁 #4 确认）
- 运行时装配：`ToolConfiguration` 声明统一 `Sandbox` Bean 并注入四类涉外工具 → `oryxos-boot`
- 验收测试：`WhitelistSandboxTest`（`tool.sandbox`）与 `FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest` 拦截回归用例 → `oryxos-tool`

**Testing Strategy（按课件“验收 harness”）**:
- 测试策略按课件“验收 harness”执行：`WhitelistSandboxTest`（覆盖文件路径允许/拒绝/相对路径穿越、Shell 命令允许/拒绝/前导空格与大小写变体、HTTP 域名精确匹配/拒绝/`*.example.com` 防 `evil-example.com` 绕过、空白名单全拒绝、生产三策略收口与 `ToolExecutor` 审计复用）及 `FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest` 的四类工具零 IO 拦截回归用例。
- 单测默认跑、集成冒烟打 `@Tag("integration")` CI 跳过；本节全部新增用例均为本地离线单测，打 `@Tag("us4-tools")` 并登记入 `tools/dev/test-groups.json`；实现完成的定义是 `./tools/dev/mvnw -B -ntp clean verify` 全绿。

**Constraints & Static Checks**:
- 避开 P3C/ASM 解析不了的 Java 18+ 语法形态（如增强 switch 的 `default ->` 写法），在 `WhitelistSandbox.enforce` 使用传统 `switch (...) { case ...: ...; break; default: ... }`；静态检查（Spotless + Checkstyle/P3C + SpotBugs + FindSecBugs + PMD + quality-baseline）是构建门禁。
- 全部测试方法名使用英文，课件原文保留在 `@DisplayName` 中。
- 质量基线只减不增（`./tools/dev/quality-baseline --check-shrink origin/main`）。

## Constitution Check

| 原则 | 检查点 | 结论 |
| --- | --- | --- |
| I 单机内核优先 | 核心阶段只实现应用层白名单一档，不提前实现容器或 microVM 强隔离，不引入新依赖 | 通过 |
| II ReAct 与工具执行统一掌控 | 四类工具继续由 `ToolExecutor` 统一调度与授权，不启用 Spring AI 自动执行 | 通过 |
| III 职责分离与契约连接 | 抽出意图导向 `Sandbox` 接口墙，四类工具依赖 `Sandbox` 接口；`oryxos-core` 不反向依赖 `oryxos-tool`，无循环依赖 | 通过 |
| IV 工具操作受控与数据边界 | 涉外 IO 首行均先过 `sandbox.enforce(...)`，空白名单 fail-closed，拒绝零副作用；文档诚实标注劝阻级边界；`SandboxAction.toString()` 不泄露敏感目标 | 通过 |
| V 分阶段审计与可恢复 | `SandboxViolationException extends OryxError("TARGET_DENIED")` 零改动复用 `ToolExecutor` → `tool_invocations` 既有审计链路，不新增表 | 通过 |
| VI 可演示可检查 | 新增 `WhitelistSandboxTest` 与四类工具零 IO 回归用例，实测验证拒绝与审计；真实模型+SQLite 链路列为剩余人工项 | 通过 |
| VII 一致性 | 三项软门禁决策均已获用户确认，偏差全部记录于 `spec.md` 与 `lesson-24-revision.md` | 通过 |

## Project Structure

### Documentation (this feature)

```text
specs/012-sandbox-boundary-refactor/
├── spec.md                         # 本功能规格（含三项已确认决策与保留偏差）
├── plan.md                         # 本文件
├── research.md                     # Phase 0 现状、依赖树、异常衔接与防绕过核查
├── data-model.md                   # Phase 1 Sandbox 契约、双构造语义与测试映射
├── quickstart.md                   # Phase 1 验证命令清单
├── checklists/requirements.md      # 规格质量检查清单
├── evidence/                       # 实施阶段基线与最终验证证据
├── lesson-24-revision.md           # 第 24 节课件修订建议与测试映射（FR-008）
└── tasks.md                        # 任务拆解（固定停点前供用户确认）
```

### Source Code (repository root)

```text
oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/error/
└── OryxError.java                                   # 改：移除 final，允许 SandboxViolationException 继承

oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/
├── ActionType.java                                  # 新：FILE_READ / FILE_WRITE / SHELL_COMMAND / HTTP_REQUEST
├── SandboxAction.java                               # 新：record(ActionType type, String target)，toString 脱敏
├── Sandbox.java                                     # 新：@FunctionalInterface void enforce(SandboxAction)
├── SandboxViolationException.java                   # 新：extends OryxError，固定 TARGET_DENIED
└── WhitelistSandbox.java                            # 新：核心阶段唯一实现（支持三大 Policy 收口 + 纯白名单构造）

oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/
├── file/ReadFileTool.java                           # 改：注入 Sandbox，authorize/execute 首行 enforce(FILE_READ)
├── file/WriteFileTool.java                          # 改：注入 Sandbox，authorize/execute 首行 enforce(FILE_WRITE)
├── file/ListDirTool.java                            # 改：注入 Sandbox，authorize/execute 首行 enforce(FILE_READ)
├── shell/ProcessPolicy.java                         # 改：补充只读 authorizeCommand(String) 供 WhitelistSandbox 复用
├── shell/ShellTool.java                             # 改：注入 Sandbox，authorize/execute 首行 enforce(SHELL_COMMAND)
├── http/ControlledHttpClient.java                   # 改：暴露只读 policy() 供单参兼容构造包装
├── http/HttpGetTool.java                            # 改：注入 Sandbox，authorize/execute 首行 enforce(HTTP_REQUEST)
├── http/HttpPostTool.java                           # 改：注入 Sandbox，authorize/execute 首行 enforce(HTTP_REQUEST)
├── notify/WebhookNotifyAdapter.java                 # 改：注入 Sandbox，authorize/send 首行 enforce(HTTP_REQUEST)
└── notify/NotifyTool.java                           # 改：支持注入 Sandbox，authorize/execute 首行 enforce(HTTP_REQUEST)

oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/
└── ToolConfiguration.java                           # 改：暴露统一 Sandbox Bean 并注入全部涉外工具

oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/
├── sandbox/WhitelistSandboxTest.java                # 新：核心白名单与绕过/空白名单/策略收口/ToolExecutor 审计回归
├── file/FileToolsTest.java                          # 改：补 Sandbox 拦截且真实文件 IO 零发生回归用例
├── shell/ShellToolsTest.java                        # 改：补 Sandbox 拦截且子进程零启动回归用例
├── http/HttpToolsTest.java                          # 改：补 Sandbox 拦截且本地 HTTP 接收器 0 请求回归用例
└── notify/NotifyToolsTest.java                      # 改：补 Sandbox 拦截且 webhook 零发送回归用例

examples/runtime.example.yaml                        # 改：补充“白名单为空 = 全部拒绝”与“劝阻级非强隔离”注释边界
tools/dev/test-groups.json                           # 改：us4-tools 登记 WhitelistSandboxTest 及 4 条新增工具回归方法
tools/dev/README.md                                  # 改：同步 us4-tools 说明与用例计数
specs/001-single-node-agent-runtime/verification.md  # 改：同步 us4-tools 分组表
```

**Structure Decision**: 保持现有九模块结构不变；所有 Sandbox 抽象、实现与测试集中落在 `oryxos-tool`，仅在 `oryxos-core` 的 `OryxError` 移除 `final`（1 词改动，已获用户确认）及在 `oryxos-boot` 的 `ToolConfiguration` 装配统一 `Sandbox` Bean。

## 实施顺序与依赖

| 阶段 | 内容 | 依赖 | 退出条件 |
| --- | --- | --- | --- |
| S0 基线核查 | 记录 `oryxos-tool` 离线依赖树、`us4-tools` 现有基线（53 项）与质量基线 | — | `evidence/baseline-snapshot.md` |
| S1 Sandbox 抽象墙与异常衔接 | 移除 `OryxError` 的 `final`；新增 `ActionType`、`SandboxAction`、`Sandbox`、`SandboxViolationException` | S0 | `oryxos-core` 与 `oryxos-tool` 编译通过 |
| S2 白名单实现与核心 harness（测试先行） | 先落 `WhitelistSandboxTest`（含路径穿越与形似域名绕过两条原样断言），同步实现 `WhitelistSandbox` 与 `ProcessPolicy.authorizeCommand` | S1 | `WhitelistSandboxTest` 全绿 |
| S3 四类工具首行接线、装配与零 IO 回归 | 改造 File/Shell/Http/Notify 工具与 `ToolConfiguration`，在四类工具测试中补齐零 IO 拦截回归与 `ToolExecutor` 审计复用验证 | S2 | `oryxos-tool` 全部单测与 `ToolIntegrationTest` 全绿 |
| S4 分组、配置说明与课件修订文档 | 更新 `examples/runtime.example.yaml`、`test-groups.json`、`tools/dev/README.md`、`verification.md` 与 `lesson-24-revision.md` | S3 | `us4-tools` 分组门禁零偏差全绿 |
| S5 全量门禁验收 | 运行 `./tools/dev/mvnw -B -ntp clean verify`、`quality-baseline --check-shrink origin/main` 与 H4 六条不变量核查 | S4 | 全绿，证据写入 `evidence/final-verification.md` |
