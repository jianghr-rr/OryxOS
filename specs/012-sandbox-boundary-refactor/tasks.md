# Tasks: Sandbox 接口先行、白名单实现与工具接线（第 23/24 节）

**Input**: Design documents from `/specs/012-sandbox-boundary-refactor/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4)

---

## Phase 1: Setup & Baseline Snapshot (S0)

- [x] T001 记录 `oryxos-tool` 离线依赖树核查结果、当前 `us4-tools` 分组清单（53 项）与质量基线现状，写入 `specs/012-sandbox-boundary-refactor/evidence/baseline-snapshot.md`

---

## Phase 2: Foundational - Sandbox 接口墙与异常衔接 (S1)

**Goal**: 先立住与具体隔离档位无关的 Sandbox 抽象墙，并按已确认软门禁完成 `SandboxViolationException extends OryxError` 衔接，为所有 User Story 奠基。

- [x] T002 移除 `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/error/OryxError.java` 的 `final` 修饰符（已确认软门禁 #4，保持构造与 `code()` 行为不变）
- [x] T003 [P] 在 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/ActionType.java` 新增四值枚举（`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`）
- [x] T004 [P] 在 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/SandboxAction.java` 新增动作值对象记录 `SandboxAction(ActionType type, String target)`（`type` 非空校验、`toString()` 屏蔽 `target`）
- [x] T005 [P] 在 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/Sandbox.java` 新增单方法接口 `void enforce(SandboxAction action)`（标注意图导向与劝阻级说明，无任何实现档位专属词汇）
- [x] T006 在 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/SandboxViolationException.java` 新增受控异常 `SandboxViolationException extends OryxError`（固定错误码 `TARGET_DENIED`）

---

## Phase 3: User Story 1 & 3 - 白名单沙箱实现、防绕过 Harness 与审计复用 (Priority: P1)

**Goal**: 遵循 harness 先行原则落地 `WhitelistSandboxTest`（含课件原样两条核心绕过断言与 `ToolExecutor` 零改动审计复用测试）与核心阶段唯一实现 `WhitelistSandbox`，确保三类允许/拒绝/绕过、空白名单 fail-closed 与生产三策略收口 100% 通过。

**Independent Test**: `./tools/dev/mvnw -B -ntp -pl oryxos-core,oryxos-tool test -Dtest=WhitelistSandboxTest`

- [x] T007 [US1] [US3] 先行在 `oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/sandbox/WhitelistSandboxTest.java` 落地 6 项测试（`@Tag("us4-tools")`，英文方法名 + `@DisplayName` 保留课件原文）：文件路径允许/拒绝/同前缀误导、相对路径穿越（`/workspace/../../outside/secret.txt` 原样断言）、Shell 首 token 允许/拒绝/前导空格与大小写变体、HTTP 通配符防形似域名绕过（`*.example.com` 放行 `api.example.com` 且拒绝 `evil-example.com` 与裸域，原样断言）、空白名单 fail-closed 全拒绝、以及生产三策略收口 + 经由未修改 `ToolExecutor` 落 `DENIED / TARGET_DENIED` 审计
- [x] T008 [US1] 更新 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/shell/ProcessPolicy.java`，补充只读命令白名单校验方法 `authorizeCommand(String command)` 供 `WhitelistSandbox` 复用（不改变既有 `authorize(Map)` 行为）
- [x] T009 [US1] 在 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/sandbox/WhitelistSandbox.java` 实现 `Sandbox`（传统 `switch` 路由避开 P3C 风险；三类校验方法全部 `private`；提供生产三策略收口构造与轻量三白名单构造；空/null 列表一律 fail-closed 拒绝）
- [x] T010 [US1] [US3] 运行 `oryxos-core,oryxos-tool` 定向测试验证 `WhitelistSandboxTest` 6 项全绿（红灯当场修）

---

## Phase 4: User Story 2 - 四类涉外工具首行接线、装配与零 IO 拦截回归 (Priority: P1)

**Goal**: 将 `Sandbox.enforce(...)` 接进 File/Shell/Http/Notify 四类内置涉外工具首行与 `ToolConfiguration` 运行时装配，同时保留既有单参构造兼容，并在四个工具测试类中分别补齐零 IO 拦截回归用例。

**Independent Test**: `./tools/dev/mvnw -B -ntp -pl oryxos-core,oryxos-tool test -Dtest=WhitelistSandboxTest,FileToolsTest,ShellToolsTest,HttpToolsTest,NotifyToolsTest`

- [x] T011 [P] [US2] 更新 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/file/ReadFileTool.java`、`WriteFileTool.java`、`ListDirTool.java`，新增注入 `Sandbox` 的构造（保留原单参构造向后兼容），在 `authorize` / `execute` 首行调用 `sandbox.enforce(new SandboxAction(FILE_READ / FILE_WRITE, path))`
- [x] T012 [P] [US2] 更新 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/shell/ShellTool.java`，新增注入 `Sandbox` 的构造（保留原单参构造向后兼容），在 `authorize` / `execute` 首行调用 `sandbox.enforce(new SandboxAction(SHELL_COMMAND, command))`
- [x] T013 [P] [US2] 更新 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/http/ControlledHttpClient.java`（暴露只读 `policy()`）、`HttpGetTool.java`、`HttpPostTool.java`，新增注入 `Sandbox` 的构造（保留原单参构造且兼容 `null` 入参），在 `authorize` / `execute` 首行调用 `sandbox.enforce(new SandboxAction(HTTP_REQUEST, url))`
- [x] T014 [P] [US2] 更新 `oryxos-tool/src/main/java/io/github/oryxlabs/oryxos/tool/notify/WebhookNotifyAdapter.java` 与 `NotifyTool.java`，新增注入 `Sandbox` 的构造（保留原构造向后兼容），在授权与外发首行调用 `sandbox.enforce(new SandboxAction(HTTP_REQUEST, url))`
- [x] T015 [US2] 更新 `oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/ToolConfiguration.java`，声明共享 `ProcessPolicy`、`HttpTargetPolicy` 与统一 `Sandbox`（`WhitelistSandbox`）Bean 并注入全部四类涉外工具
- [x] T016 [P] [US2] 在 `oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/file/FileToolsTest.java` 新增沙箱拦截零文件 IO 回归用例（`fileTools_sandboxDenialPreventsAnyFileIo`）
- [x] T017 [P] [US2] 在 `oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/shell/ShellToolsTest.java` 新增沙箱拦截零子进程启动回归用例（`shell_sandboxDenialPreventsProcessExecution`）
- [x] T018 [P] [US2] 在 `oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/http/HttpToolsTest.java` 新增沙箱拦截零本地 HTTP 请求回归用例（`httpTools_sandboxDenialPreventsAnyNetworkIo`）
- [x] T019 [P] [US2] 在 `oryxos-tool/src/test/java/io/github/oryxlabs/oryxos/tool/notify/NotifyToolsTest.java` 新增沙箱拦截零 webhook 发送回归用例（`notify_sandboxDenialPreventsWebhookDelivery`）
- [x] T020 [US2] 运行 `oryxos-tool` 全量单测及 `oryxos-boot` 的 `ToolIntegrationTest` 验证四类工具接线与既有全部工具契约零回归（红灯当场修）

---

## Phase 5: User Story 4 - 分组登记、配置边界说明与课件修订文档 (Priority: P2)

**Goal**: 同步测试分组门禁与计数说明，明确写出“白名单为空 = 什么都不允许”与“劝阻级非强隔离”配置边界，并交付第 24 节课件修订建议文档。

**Independent Test**: `./tools/dev/mvnw -B -ntp test -Dgroups=us4-tools`

- [x] T021 [P] [US4] 更新 `examples/runtime.example.yaml`，在 `tools` 白名单配置段明确注释“白名单为空列表 = 什么都不允许（fail-closed）”与“应用层白名单为劝阻级防线、非进程/网络强隔离”
- [x] T022 [US4] 更新 `tools/dev/test-groups.json`，在 `us4-tools` 分组登记 `WhitelistSandboxTest`（6 项）及 `FileToolsTest`/`ShellToolsTest`/`HttpToolsTest`/`NotifyToolsTest` 新增 4 项（总数 53 → 63）
- [x] T023 [P] [US4] 更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md` 中的 `us4-tools` 分组说明与类清单
- [x] T024 [P] [US4] 编写 `specs/012-sandbox-boundary-refactor/lesson-24-revision.md`，完整记录全部保留偏差与三项已确认决策、真实代码行级定位、验收测试映射表与剩余人工验收项
- [x] T025 [US4] 运行 `./tools/dev/mvnw -B -ntp test -Dgroups=us4-tools` 验证 63 项全部通过且 `test_report_gate.py` 零偏差

---

## Phase 6: Polish & Full Gate Verification (S5)

- [x] T026 运行 `./tools/dev/mvnw -B -ntp clean verify` 全量构建、格式与静态安全门禁（Spotless/Checkstyle/P3C/SpotBugs/FindSecBugs/PMD）以及前序第 16~22 节全部测试回归
- [x] T027 运行 `./tools/dev/quality-baseline --check-shrink origin/main` 验证质量基线只减不增，并逐项核查 H4 六条全局不变量与 `ToolExecutor` 零改动
- [x] T028 将全量验证输出、交付物存在性核对与 H4 自查结论写入 `specs/012-sandbox-boundary-refactor/evidence/final-verification.md`

---

## Dependencies & Execution Order

- **Phase 1 (T001)** → 完成后进入 Phase 2
- **Phase 2 (T002, T003, T004, T005 并行 → T006)**：建立 Sandbox 接口墙与异常衔接
- **Phase 3 (T007 先行 → T008, T009 → T010)**：依赖 Phase 2；先写核心绕过与审计回归测试，再实现 `WhitelistSandbox`
- **Phase 4 (T011~T014 并行 → T015；T016~T019 并行 → T020)**：依赖 Phase 3；四类工具接线与零 IO 回归用例
- **Phase 5 (T021, T022 → T023, T024 并行 → T025)**：依赖 Phase 4
- **Phase 6 (T026 → T027 → T028)**：依赖全部前序任务完成
