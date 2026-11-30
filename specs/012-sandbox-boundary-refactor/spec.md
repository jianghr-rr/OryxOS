# Feature Specification: Sandbox 接口先行、白名单实现与工具接线（对齐第 23/24 节课件与技术方案）

**Feature Branch**: `012-lesson24-sandbox-boundary`（规格目录名 `012-sandbox-boundary-refactor`；分支从已合入 PR #14 的 `origin/main` `f42f368` 切出）

**Created**: 2026-11-30

**Status**: Draft

**Input**: User description: "第24节需求：Sandbox 沙箱隔离层——为 Agent 涉外执行动作建立与具体隔离档位解耦的统一约束边界，在核心阶段提供应用层白名单校验实现并接入既有文件、Shell、HTTP 与通知工具，保证越界动作在产生真实 IO 前被阻断并复用既有工具失败审计。以第23节评审结论为设计前提（接口表达意图而非实现、核心阶段只做应用层白名单且诚实标注劝阻级边界、容器与 microVM 按信号演进、纵深防御配套贯穿各阶段），沿用 005/006/008/009/010/011 的边界对齐规则与本次软门禁确认结论：ActionType 采用 TechnicalSolution §6.7 四值（FILE_READ / FILE_WRITE / SHELL_COMMAND / HTTP_REQUEST），SandboxViolationException 继承 OryxError（固定错误码 TARGET_DENIED，移除 OryxError 的 final 以实现 ToolExecutor 零改动复用与既有测试双兼容），权威白名单配置保持工作区 runtime.yaml 零新增依赖，补齐 WhitelistSandboxTest 与四类工具零 IO 拦截回归用例，同步 us4-tools 测试分组并交付第24节课件修订建议。"

## 背景与现状（规格输入）

本规格覆盖 OryxOS 的 **Sandbox 沙箱边界层（意图导向的统一沙箱接口、动作与违规异常模型、核心阶段应用层白名单实现、四类内置涉外工具首行接线与既有审计链路复用）**，是一次**保持既有安全基线与外部行为兼容**的架构收口、接口补齐与验收 harness 落地。
输入是仓库内 `docs/第23节：Sandbox 原理解析、业界方案与 OryxOS 设计评审.md`（设计评审素材）、`docs/第24节：Sandbox 实现与代码讲解.md`（下称“课件”）、`docs/TechnicalSolution.md`（§1.1 决策六、§6.7、§6.8、§10）与 2026-11-30 当前检出的代码。课件是教学示意，凡与已确认宪章 v1.0.0、技术方案 §6.7 及本次用户确认结论冲突处，以后者为准（见“保留的偏差与已确认决策”）。

### 课件原则与当前代码对照

| 课件 / 技术方案要求 | 当前实现 | 结论 |
| --- | --- | --- |
| 接口先行、表达意图而非实现：定义中立的沙箱约束接口与动作载体，签名不携带白名单、容器镜像或 microVM 专属词，未来升级容器/microVM 时只需新增实现类、调用方零改动 | 仓库尚无 `sandbox` 包；文件、Shell、HTTP、通知四类工具分别直接依赖 `FileAccessPolicy`、`ProcessPolicy`、`HttpTargetPolicy` / `ControlledHttpClient`，各自调用分散的 `authorize(...)` | **需补齐：在工具模块新增意图导向的统一沙箱接口、动作值对象、四值动作类型与违规异常** |
| 核心阶段唯一实现：应用层白名单校验，覆盖文件（含 `..` 路径穿越标准化拦截）、Shell 命令（首 token 白名单与前导空格/大小写处理）、HTTP 域名（精确匹配与 `*.example.com` 点号边界通配符）；空白名单默认全拒绝（fail-closed）；诚实标注为劝阻级防线 | `FileAccessPolicy`、`ProcessPolicy`、`HttpTargetPolicy` 已具备比教学版更严格的生产校验（读写分离、控制文件保护、符号链接防逃逸、绝对路径命令与脚本目录校验、scheme+host+port 与逐跳重定向校验），但未收口到统一沙箱实现背后 | **需补齐：新增白名单沙箱实现，生产态收口既有三大策略，同时提供轻量纯白名单构造支撑独立单测与绕过回归** |
| 四类涉外工具（文件读写列目录、Shell、HTTP GET/POST、Notify）在执行首行先调用统一沙箱校验，拒绝后真正 IO/进程/网络请求零发生 | 四类工具目前调用各自策略类而非统一沙箱接口 | **需改造：四类工具注入统一沙箱接口并在授权/执行首行先过校验，装配层统一注入同一白名单沙箱实例，同时保留既有单参构造兼容既有测试** |
| 失败路径复用工具执行器既有审计：沙箱违规抛出的受控异常被既有失败路径接住，记入 `tool_invocations`（拒绝状态与可读原因），不修改工具执行器、不新增审计表 | 工具执行器在授权阶段捕获统一受控错误（`OryxError`）并落 `DENIED` 审计记录，原 `OryxError` 为 `final` 导致无法直接由沙箱异常继承 | **需按已确认方案衔接：移除 `OryxError` 的 `final`，让沙箱违规异常继承它并固定错误码 `TARGET_DENIED`，实现工具执行器零改动自动落审计且兼容全部既有测试** |
| 验收 harness：`WhitelistSandboxTest`（三类允许+拒绝+路径穿越/前导空格与大小写/形似域名绕过+空白名单全拒绝）及四类工具零 IO 拦截回归用例 | 尚无 `WhitelistSandboxTest`；四类工具测试尚未覆盖通过可替换自定义沙箱替身验证拦截与零底层执行调用 | **需补齐：新增 `WhitelistSandboxTest` 并补齐四类工具的沙箱拦截零 IO 回归用例，纳入既有工具测试分组** |

### 保留的偏差与已确认决策（不按课件教学版改动）

| 课件写法 | 保留的已确认依据 |
| --- | --- |
| `ActionType` 为三值：`FILE_ACCESS`、`SHELL_EXEC`、`HTTP_REQUEST` | **用户已确认采用技术方案 §6.7 四值**：`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`。读写分离天然对齐现行 `allowed_read_paths` / `allowed_write_paths` 生产策略；轻量构造中 `FILE_READ` 与 `FILE_WRITE` 同路由至文件路径白名单校验 |
| `SandboxViolationException extends RuntimeException` | **用户已确认衔接方案**：移除 `OryxError` 的 `final` 修饰符，令 `SandboxViolationException extends OryxError`（固定错误码 `TARGET_DENIED`）。如此沙箱违规异常既是独立语义异常、又是 `OryxError` 子类，工具执行器零改动即可按 `DENIED` / `TARGET_DENIED` 落 `tool_invocations`，且全部既有工具测试零破坏 |
| 在 `application.yaml` 配置 `file.allowed_paths` / `shell.allowed_commands` / `http.allowed_domains`，并在工具模块提供三个 Spring Boot `@ConfigurationProperties` 记录类 | **用户已确认沿用 009/010/011 边界对齐模式**：依宪章 v1.0.0 与 spec 001~011，工作区 `runtime.yaml` 是唯一权威运行配置源（`tools.file.allowed_read_paths`/`allowed_write_paths`、`tools.shell.allowed_commands`/`allowed_script_paths`、`tools.http.allowed_targets`），且工具模块刻意不引入 `spring-boot` 依赖（零新增依赖）；配置为空列表时默认全拒绝，写入配置说明与修订文档 |
| 工具聚合为带 Spring AI `@Tool` 注解的 `FileTools` / `ShellTools` / `HttpTools` / `NotifyTools` 四个类 | 依据宪章 II（禁止 Spring AI 自动工具执行）与 spec 001/009/010：生产中九个内置工具按职责拆为独立 `OryxTool` 实现（`ReadFileTool` / `WriteFileTool` / `ListDirTool`、`ShellTool`、`HttpGetTool` / `HttpPostTool`、`NotifyTool` 配合 `WebhookNotifyAdapter`），均在授权/执行首行接入 `Sandbox.enforce(...)` |
| 验收测试使用 Mockito `verify(executor, never())` 与中文测试方法名 | 工具模块不新增 Mockito 依赖，零 IO 断言通过真实临时文件系统状态、进程未启动计数、本地回环 `HttpServer` 请求计数为 0 与录制事件替身严格证明；全部测试方法名按 `oryxos-lesson-dev` 门禁采用语义等价英文名，并用 `@DisplayName` 保留课件中文原文 |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 意图导向的沙箱抽象墙与白名单防绕过校验（Priority: P1）

平台维护者需要一道与具体隔离档位完全解耦的沙箱抽象接口墙，并在核心阶段落地应用层白名单实现，确保文件路径、Shell 命令与 HTTP 域名三类动作均遵守“允许列表放行、列表外拒绝、空白名单默认全拒绝”，且能够阻断相对路径穿越、命令前导空格或大小写变体以及通配符域名的形似域名绕过。

**Why this priority**: 沙箱抽象接口是第 23 节确立的长期架构墙，而防绕过校验是安全模块验收 harness 的核心守点——接口一旦混入白名单或容器专属词汇，未来升级容器或 microVM 就必须重写所有调用方；绕过缺口不堵上，第一道防线就会失效。

**Independent Test**: 运行 `WhitelistSandboxTest`，验证三类校验的允许/拒绝成对场景、`/workspace/../../outside/secret.txt` 相对路径穿越拦截、Shell 命令首 token 前导空格与大小写变体处理、`*.example.com` 放行 `api.example.com` 同时拒绝 `evil-example.com` 与裸域 `example.com`，以及空白名单配置下三类动作全部拒绝。

**Acceptance Scenarios**:

1. **Given** 白名单沙箱仅允许文件根目录 `/workspace`，**When** 校验 `/workspace/report.txt` 与 `/workspace/../../outside/secret.txt`，**Then** 合法子路径放行，相对路径穿越被拦并抛出沙箱违规异常。
2. **Given** 白名单沙箱仅允许 Shell 命令 `ls`，**When** 校验 `ls -la`、`   ls -la`、`rm -rf /`、`LS -la` 与空白命令，**Then** 合法命令及带前导空格的合法首 token 放行，未授权命令、大小写变体及空白命令被拦并抛出沙箱违规异常。
3. **Given** 白名单沙箱仅允许 HTTP 域名 `*.example.com` 与精确域名 `api.trusted.test`，**When** 校验 `https://api.example.com/x`、`https://api.trusted.test/v1`、`https://evil-example.com/x`、`https://example.com/x` 与非法 URL，**Then** 合法子域与精确域名放行，形似域名 `evil-example.com`、裸域及非法 URL 全部被拦并抛出沙箱违规异常。
4. **Given** 三类白名单均为空集合（未配置任何允许项），**When** 对任意文件路径、Shell 命令或 HTTP URL 执行校验，**Then** 全部动作被明确拒绝，不退化为放行全部。
5. **Given** 面向未来扩展的容器或 microVM 沙箱设计审视，**When** 检查统一沙箱接口与动作模型的方法签名，**Then** 签名仅表达动作意图与目标，不出现白名单、容器镜像或虚拟机配置等单一档位专属字段，可由任意强隔离实现直接承接。

---

### User Story 2 - 四类涉外工具首行接线与零副作用拦截回归（Priority: P1）

当 Agent 调用文件读写列目录、Shell 执行、HTTP GET/POST 或出站通知工具时，每个工具必须在执行任何真实文件 IO、子进程启动或网络发包之前，先调用注入的统一沙箱接口执行校验；一旦沙箱拒绝，操作立即终止，真实底层副作用次数严格为 0。

**Why this priority**: 第 24 节的核心价值验证是“接口设计对了，接入成本极低且调用方不感知底层档位”——四类工具都只依赖统一沙箱接口，替换任意沙箱实现时工具业务逻辑与 IO 代码无需改动，且越界时绝不触发实际副作用。

**Independent Test**: 分别在 `FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest`（以及装配层回归测试）中注入统一白名单沙箱与可记录调用顺序/拒绝行为的自定义沙箱替身，验证越界输入触发沙箱违规异常且底层文件、进程、本地 HTTP 接收器与通知适配器实际调用次数严格为 0。

**Acceptance Scenarios**:

1. **Given** 文件工具（`read_file`、`write_file`、`list_dir`）注入了统一沙箱，**When** 传入白名单外路径或穿越路径，**Then** 沙箱在任何文件读写前拦截并抛出沙箱违规异常，目标路径不产生创建或修改副作用。
2. **Given** Shell 工具注入了统一沙箱，**When** 传入白名单外命令或受拒绝动作，**Then** 沙箱在启动子进程前拦截并抛出沙箱违规异常，不产生任何子进程执行与外部副作用。
3. **Given** HTTP 工具（`http_get`、`http_post`）注入了统一沙箱，**When** 传入白名单外 URL，**Then** 沙箱在发起网络连接前拦截并抛出沙箱违规异常，本地回环接收器收到请求数为 0。
4. **Given** 通知工具链路（`notify` 及通用 webhook 适配器）注入了统一沙箱，**When** 通知目标 URL 位于白名单外，**Then** 沙箱在任何 webhook 发包前拦截并抛出沙箱违规异常，本地回环接收器收到请求数为 0。
5. **Given** 装配层构建运行时工具集，**When** 装配全部涉外工具，**Then** 四类工具共享同一受控白名单沙箱实例，同时既有单参测试构造方法保持向后兼容、零破坏。

---

### User Story 3 - 失败路径无缝复用工具执行器既有审计链路（Priority: P1）

当任意工具因沙箱拦截抛出沙箱违规异常时，统一工具执行器必须在自身代码零改动的前提下接住该异常，将其归类为拒绝结果（错误码 `TARGET_DENIED`）并写入既有 `tool_invocations` 审计记录，且将脱敏后的失败原因回传给模型，不新增独立沙箱审计表或旁路审计逻辑。

**Why this priority**: 第 24 节强调“Sandbox 拒绝和 Sandbox 放行走完全同一条后续路径”，审计复用是验证沙箱自然融入既有工具框架的关键证据，也直接守住宪章 V 的审计闭环。

**Independent Test**: 通过真实 `ToolExecutor` 执行一次被白名单沙箱拦截的工具调用（如仅允许某命令却调用白名单外命令，或越界文件/HTTP 调用），断言返回结果状态为 `DENIED`、错误码为 `TARGET_DENIED`、审计记录写入 `tool_invocations` 语义记录且可读错误原因完整保留、未触发重试、未产生真实 IO。

**Acceptance Scenarios**:

1. **Given** 一个只允许特定命令或目标的白名单沙箱已接入工具并挂入统一工具执行器，**When** 模型发起一次白名单外的工具调用，**Then** 工具执行器无需任何新增分支即可捕获沙箱违规异常，返回拒绝结果（`DENIED`、`TARGET_DENIED`）并写入包含可读拒绝原因的审计记录。
2. **Given** 沙箱拒绝一次具有可重试标记的只读工具调用（如 `read_file` 或 `http_get`），**When** 通过统一工具执行器调度，**Then** 执行器立即拒绝且重试次数为 0，不反复撞击被拒绝的目标。

---

### User Story 4 - 测试分组同步、前序零回归与课件差异可追溯（Priority: P2）

维护者与学员在落地第 24 节后，需要确保新增的沙箱测试类与四类工具零 IO 回归用例全部纳入既有工具测试分组门禁、配置边界（空白名单 = 全部拒绝、劝阻级边界声明）清晰写入配置文档、前序第 16~22 节全部测试零回归，且第 24 节课件与生产实现之间的每一处保留偏差均有修订建议文档可追溯。

**Why this priority**: 保持测试报告门禁零偏差、质量基线只减不增、以及教学文档与生产实现之间口径透明，为后续第 25 节（定时任务）与第 27/28 节端到端串联提供稳定基线。

**Independent Test**: 运行 `us4-tools` 分组测试、全量构建验证与质量基线缩减检查全部通过；逐条核对配置说明与第 24 节课件修订建议文档。

**Acceptance Scenarios**:

1. **Given** 新增的 `WhitelistSandboxTest` 及四类工具新增的沙箱拦截回归用例，**When** 登记入 `tools/dev/test-groups.json` 并运行 `us4-tools` 与全量 `clean verify`，**Then** 测试报告门禁用例数零偏差，全量构建、格式、静态检查、安全扫描与质量基线检查全部通过。
2. **Given** 仓库配置示例说明与第 24 节课件修订建议文档，**When** 核查“空白名单 = 什么都不允许”、“应用层白名单仅劝阻非强隔离”声明及保留偏差映射表，**Then** 每项边界声明与代码/测试路径均准确可查。

---

### Edge Cases

- 白名单配置为空列表或省略对应小节时：默认拒绝一切动作（fail-closed），绝不将空白名单解释为“不校验”。
- 文件路径为 `null`、空字符串、纯空白、包含 `..` 多级路径穿越（如 `/workspace/../../outside/secret.txt` 或 `../outside.txt`）、指向受保护控制文件（如 `runtime.yaml`、`secrets.local.yaml`、`AGENT.md`、`*.db`）或指向工作区外的符号链接：均在文件 IO 发生前抛出沙箱违规异常。
- 文件路径使用同前缀误导目录名（如白名单为 `/workspace`，请求 `/workspace-evil/secret.txt`）：由于使用 `Path.startsWith(Path)` 路径段比对而非字符串前缀比对，必须被正确拒绝。
- Shell 命令为 `null`、空字符串、纯空白、仅前导空格后跟白名单外命令、或命令名大小写变体（如白名单仅 `ls` 时传入 `LS`）：在进程启动前拒绝；前导空格后跟合法首 token（如 `"  ls -la"`）按首 token 规则正确识别。
- HTTP URL 为 `null`、空字符串、非法 URI 语法、缺少 host（如 `file:///etc/passwd` 或 `http:///path`）、使用裸域 `example.com` 试图匹配 `*.example.com`、使用形似域名 `evil-example.com` 试图绕过 `*.example.com`、或目标返回指向白名单外域名的 302 重定向：全部在未授权网络请求发生前被拒绝。
- HTTP 域名大小写混合（如 `https://API.EXAMPLE.COM/x` 匹配 `*.example.com`）与尾部点号（如 `api.example.com.`）：规范化小写去尾点后再匹配，防止误判或大小写绕过。
- 生产配置采用 `runtime.yaml` 完整策略（含读写路径分离、脚本路径白名单与 HTTP scheme+host+port 约束）时：`WhitelistSandbox` 保持原有全部强安全约束零降级。

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: 系统 MUST 在工具模块定义意图导向且与实现档位无关的统一沙箱抽象契约：`Sandbox`（单方法 `enforce(SandboxAction)`）、动作值对象 `SandboxAction(ActionType type, String target)`、四值枚举 `ActionType`（`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`）与受控违规异常 `SandboxViolationException`；接口与动作模型签名 MUST NOT 包含白名单、容器镜像或虚拟机配置等任何单一实现档位专属概念。
- **FR-002**: 系统 MUST 提供核心阶段唯一沙箱实现 `WhitelistSandbox`，支持文件、Shell、HTTP 三类私有校验逻辑对外仅暴露 `enforce(SandboxAction)` 入口；文件路径校验 MUST 经路径标准化防 `..` 穿越与路径前缀边界绕过；Shell 命令校验 MUST 校验首 token 并正确处理前导空格与大小写变体；HTTP 域名校验 MUST 支持精确匹配与 `*.domain` 点号边界子域通配符（放行 `api.example.com`、拒绝 `evil-example.com` 与裸域 `example.com`）；任一白名单为空时 MUST 默认拒绝全部对应动作（fail-closed）。
- **FR-003**: `WhitelistSandbox` MUST 同时满足两种运行形态：① 生产运行形态无缝收口工作区 `runtime.yaml` 驱动的既有 `FileAccessPolicy`、`ProcessPolicy` 与 `HttpTargetPolicy`，保持读写分离、控制文件保护、符号链接防逃逸、绝对命令与脚本路径限制、scheme+host+port 与逐跳重定向校验零降级；② 轻量纯白名单构造形态支持传入文件根路径列表、允许命令列表、允许域名模式列表，直接支撑独立单测与绕过回归验证。
- **FR-004**: 四类涉外内置工具——文件工具（`ReadFileTool`、`WriteFileTool`、`ListDirTool`）、Shell 工具（`ShellTool`）、HTTP 工具（`HttpGetTool`、`HttpPostTool`）与通知链路（`WebhookNotifyAdapter` / `NotifyTool`）——MUST 在授权与执行入口首行调用注入的 `Sandbox.enforce(...)`，在沙箱拒绝时立即中断且零底层文件/进程/网络 IO；装配层 MUST 为四类工具统一注入同一 `WhitelistSandbox` 实例，同时保留既有单参构造方法确保既有测试源码与行为 100% 兼容。
- **FR-005**: `SandboxViolationException` MUST 继承 `OryxError`（移除 `OryxError` 的 `final` 修饰符）并固定错误码为 `TARGET_DENIED`；`ToolExecutor` MUST 保持零代码改动即可自动捕获沙箱违规异常、返回 `DENIED` 结果（零重试）并将脱敏拒绝原因写入既有 `tool_invocations` 审计链路，不新增独立沙箱审计表。
- **FR-006**: 系统 MUST 落地第 24 节验收 harness：`WhitelistSandboxTest`（覆盖文件路径允许/拒绝/相对路径穿越、Shell 命令允许/拒绝/前导空格与大小写变体、HTTP 域名精确匹配/拒绝/`*.example.com` 放行子域并拦截 `evil-example.com`、空白名单全拒绝、以及生产三大策略收口行为）以及四类工具（`FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest`）各自至少一条“白名单外输入经 `Sandbox.enforce(...)` 被拦且真实 IO 零发生”回归用例与 `ToolExecutor` 审计复用验证；课件写出代码的两个核心绕过回归测试断言 MUST 原样落地，全部测试方法名使用英文并通过 `@DisplayName` 保留课件中文原文。
- **FR-007**: 新增测试类与新增回归方法 MUST 全部打上 `@Tag("us4-tools")` 并登记入 `tools/dev/test-groups.json` 的 `us4-tools` 分组，同步更新 `tools/dev/README.md`、`specs/001-single-node-agent-runtime/verification.md` 与配置说明（明确标注“白名单为空 = 什么都不允许”及“应用层白名单为劝阻级防线、非进程/网络强隔离”）。
- **FR-008**: 本次变更除按已确认软门禁移除 `OryxError` 的 `final` 修饰符外，MUST 不修改其他前序第 16~22 节的公共接口与数据库表结构，不新增第三方依赖，不破坏既有测试与质量基线（质量基线只减不增），并 MUST 交付第 24 节课件修订建议文档（`lesson-24-revision.md`）记录全部保留偏差、代码定位与测试映射。

### 明确不做（边界）

- 不实现容器级隔离（Docker / Linux namespace / cgroups / seccomp）。
- 不实现 microVM 级隔离（Firecracker / Kata Containers / gVisor）或完整虚拟机/物理隔离。
- 不使用已废弃/不可用的 Java `SecurityManager`。
- 不修改 `ToolExecutor` 审计逻辑，不新增独立沙箱审计表或旁路审计通道。
- 不实现 Profile 级细粒度 Tool Policy（allow/deny 规则引擎，归扩展阶段）。
- 不向 `oryxos-tool` 引入 `spring-boot` 依赖或新增 `application.yaml` 的 `@ConfigurationProperties` 绑定，不新增白名单管理 REST 端点。
- 不新增或升级任何第三方依赖（不引入 Mockito 等新测试库）。

### Key Entities *(include if feature involves data)*

- **沙箱契约（Sandbox）**: 表达“在受控环境内校验并约束一次外部动作”的统一抽象接口，唯一方法 `enforce(SandboxAction)`，屏蔽核心阶段白名单与未来容器/microVM 实现差异。
- **沙箱动作（SandboxAction）**: 动作意图值对象，包含动作类型（`ActionType`）与纯字符串目标（`target`），不含任何实现档位专属字段；`toString()` 对敏感目标保持审慎安全边界。
- **动作类型（ActionType）**: 四值枚举（`FILE_READ`、`FILE_WRITE`、`SHELL_COMMAND`、`HTTP_REQUEST`），覆盖文件读写分离、Shell 命令与 HTTP/Webhook 外发请求。
- **沙箱违规异常（SandboxViolationException）**: 受控运行时异常，继承 `OryxError` 并固定错误码 `TARGET_DENIED`，携带可读且不含明文密钥的拒绝原因，天然融入 `ToolExecutor` 既有拒绝与审计路径。
- **白名单沙箱（WhitelistSandbox）**: 核心阶段唯一 `Sandbox` 实现，按 `ActionType` 路由到文件、Shell、HTTP 三类私有校验逻辑，遵循空白名单全拒绝原则，并诚实标注为应用层劝阻级防线。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: `WhitelistSandboxTest` 存在于 `oryxos-tool` 且 100% 通过，完整覆盖文件路径（含相对路径穿越）、Shell 命令（含前导空格与大小写变体）、HTTP 域名（含 `*.example.com` 放行 `api.example.com` 且拦截 `evil-example.com`）与空白名单全拒绝场景。
- **SC-002**: 四类涉外工具（`FileToolsTest`、`ShellToolsTest`、`HttpToolsTest`、`NotifyToolsTest`）的沙箱拦截回归用例 100% 通过，每类均验证越界输入触发 `SandboxViolationException` 且真实文件写入、子进程启动、网络请求次数严格等于 0。
- **SC-003**: 经由未修改的 `ToolExecutor` 执行一次被沙箱拒绝的工具调用时，100% 返回 `DENIED` / `TARGET_DENIED`、重试次数为 0、并写入包含可读拒绝原因的审计记录。
- **SC-004**: `us4-tools` 分组门禁、前序第 16~22 节全部回归测试与全量工程构建门禁（`./tools/dev/mvnw -B -ntp clean verify` 与 `./tools/dev/quality-baseline --check-shrink origin/main`）100% 通过，零新增依赖、零新增基线告警。
- **SC-005**: 配置说明明确写明“白名单为空 = 什么都不允许”与“应用层白名单非强隔离”边界，第 24 节课件修订建议文档完整记录全部保留偏差、真实代码定位、测试映射与剩余人工验收项（真实链路配白名单跑命令核查 `tool_invocations`、接口中立性 microVM 反向复核）。

## Assumptions

- 第 23 节评审课不产码，其确立的“隔离强度与开销跷跷板、接口表达意图、用 microVM 反向校验接口中立性、信号驱动升级与纵深防御”原则作为本规格设计前提。
- 前序第 16、17、18、19、20、22 节交付的 Provider、ReAct、ToolExecutor、CLI、会话层、Notify、Tool 体系与 Memory 均已在代码库就位。
- 本规格基于用户在开工软门禁阶段明确确认的三项决策：`ActionType` 采用技术方案 §6.7 四值、`SandboxViolationException` 继承去除 `final` 后的 `OryxError`、权威配置继续保持工作区 `runtime.yaml`。
- 使用真实 LLM 配合仅允许单命令的白名单在真实 SQLite 数据库中端到端核查 `tool_invocations` 属于人工集成验证项，离线自动化测试使用可控回环与临时工作区完成等效链路验证。
