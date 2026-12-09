# Feature Specification: 插件化 Agent 定义与运行时注册能力（对齐第 29 节课件与技术方案 §11.1~11.2）

**Feature Branch**: `015-lesson29-plugin-agent`（规格目录 `specs/015-plugin-agent-runtime`；分支从包含第 26 节交付物的 `014-lesson26-web-boundary` 切出）

**Created**: 2026-12-05

**Status**: Draft

**Input**: User description: "第29节需求：插件化 Agent——用声明式 Agent 目录（含 Skill 子指令）定义业务 Agent，并补齐底座运行时注册能力。背景与价值：前 28 节交付的是通用底座能力，业务 Agent 应通过声明式文件目录插进工作区即可生效、无需改动一行底座代码；当前新增 Agent 目录后仍需重启进程才能进入注册表与定时调度，且缺少技能声明所需工具与 Agent 授权工具之间的一致性告警。沿用 008~014 边界对齐模式与开工软门禁已确认的四项决策：以 TechnicalSolution §11 单目录 AGENT.md 与既有生产契约为准，补齐运行时注册与定时句柄留存、补齐 required_tools 一致性缺失告警、落地 daily-greeting 示例 Agent 目录与课件点名的三套验收 harness 测试，并交付第 29 节课件修订建议。"

## 背景与现状（规格输入）

本规格覆盖 OryxOS 的 **插件化 Agent 声明式定义与运行时注册边界**，对应 `docs/第29节：插件化 Agent 用 Skill 定义一个 Agent.md`（下称“课件”）与 `docs/TechnicalSolution.md`（§10、§11.1~11.2）。凡课件旧版双文件示意与已确认宪章 v1.0.0、技术方案 §11.1~11.2 及本次维护者软门禁确认结论冲突处，均以后者为准（见下表）。

### 课件原则与现行方案对照及已确认决策

| 维度 | 课件教学写法（旧双文件模型） | 已确认的现行架构决策（TechnicalSolution §11 + 软门禁确认） |
| --- | --- | --- |
| Agent 定义形态 | `.oryxos/skills/daily-greeting.md` + `.oryxos/profiles/daily-greeting.yaml` 两份分离文件 | **单目录自足模型**（宪章原则 III）：`.oryxos/agents/<name>/AGENT.md`（frontmatter 派生运行配置，正文为任务指令）+ 可选 `skills/*.md` 子指令；不复活已取消的 `.oryxos/profiles/` 与全局 `.oryxos/skills/` |
| 运行时注册落位 | `ProfileRegistry.register(profile)`、`ProfileLoader`、`ProfileValidationException` | 在既有核心目录注册表上扩展运行时注册能力，**与启动扫描加载复用同一套定义解析、Provider/工具/定时校验逻辑**，非法定义抛出的错误类型与错误消息与启动路径完全一致 |
| 定时运行时注册与句柄表 | `AgentScheduler.registerProfile(profile)` + `scheduledTasks` 句柄表 | 在既有核心调度协调器上扩展单个 Agent 运行时定时注册能力，**与启动初始化复用同一段注册逻辑**，并在内部句柄表中留存定时注册句柄，为第 30 节更新/注销铺路；核心模块继续保持零框架依赖 |
| `required_tools` 一致性校验 | Skill frontmatter 的 `required_tools` 与 Profile `tools` 比对，缺失则告警 | 支持 Agent 目录内 `skills/*.md` 子指令（及 `AGENT.md` 可选）frontmatter 声明 `required_tools`，加载/运行时注册时与该 Agent 授权的 `tools` 列表比对，凡存在未授权工具即产生明确告警日志（不阻断加载、不越权自动授予） |
| 示例参照物 | `.oryxos/skills/daily-greeting.md` + `.oryxos/profiles/daily-greeting.yaml` | 落地 `examples/agents/daily-greeting/AGENT.md`（及可选 `skills/` 子指令示例），遵循现行 `schema_version: 1` 规范与最小权限（仅 `notify`），作为声明式定义参照物 |
| 验收 harness 与修订建议 | `ProfileRegistryRuntimeTest`、`AgentSchedulerRegisterTest`、`SkillConsistencyTest`（含中文方法名） | 在核心模块落地课件点名的 3 个测试类，直接验证现行生产核心类真实行为，方法名采用语义等价英文并用 `@DisplayName` 保留课件原文；同步测试分组并交付 `lesson-29-revision.md` |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 运行时注册新 Agent 且与启动加载共用同一套校验（Priority: P1）

平台运营或上层生命周期服务（第 30 节）在系统运行期间新增一个声明式 Agent 定义后，能够无需重启进程就将其注册进运行态目录并立即可查可用；同时，运行时注册必须与启动扫描走完全相同的校验路径，确保任何非法定义（如引用不存在的 Provider、未注册的工具、非法目录/名称或非法 cron）在两条路径下产生完全一致的错误类型与错误消息，杜绝“文件启动加载和运行时注册行为漂移”。

**Why this priority**: 这是第 29 节最核心的机制短板与验收守点；运行时注册与启动加载共用同一段校验代码，是第 30 节 API 创建 Agent 行为可靠的先决条件。

**Independent Test**: 离线运行核心模块的 `ProfileRegistryRuntimeTest`，验证合法 Agent 运行时注册后立即可查，以及非法 Agent 在启动加载路径与运行时注册路径下产生的错误类型与错误消息逐字一致。

**Acceptance Scenarios**:

1. **Given** 一个已初始化的运行态 Agent 目录与一个合法的 Agent 定义，**When** 在运行时执行注册，**Then** 紧接着按名称查询该 Agent 立即返回可用配置，无需重建整个目录或重启进程。
2. **Given** 一个包含非法配置的 Agent 定义（例如引用不存在的 Provider、未授权/未注册的工具或非法定时表达式），**When** 分别通过启动加载路径和运行时注册路径处理该定义，**Then** 两条路径均拒绝该定义，且产生的错误类型与错误消息完全一致，同时不会污染目录中已有的合法 Agent。
3. **Given** 运行时重复注册同名合法 Agent（例如配置更新场景），**When** 再次注册，**Then** 目录中的条目以原子、线程安全方式更新为新定义且立即可查。

---

### User Story 2 - 运行时为单个 Agent 注册定时任务并留存句柄（Priority: P1）

当新 Agent 在运行时注册进入底座时，调度器需要能够单独为该 Agent 注册其声明的所有定时任务（与启动时批量注册复用同一段代码），将配置的 cron 表达式、显式时区与触发消息准确传递给底层定时触发器，并在句柄表中留存该任务的注册句柄，为后续（第 30 节）更新或注销定时任务提供前提。

**Why this priority**: 没有运行时定时注册与句柄留存，新注册的定时 Agent 就无法在免重启的情况下“自己按点跑起来”，也无法在后续被安全注销或更新。

**Independent Test**: 离线运行核心模块的 `AgentSchedulerRegisterTest`，不等待真实系统时钟流逝，验证运行时为单个 Agent 注册定时任务后句柄表中存在对应记录，且底层定时器收到的 cron 表达式与显式时区与配置一致。

**Acceptance Scenarios**:

1. **Given** 一个处于运行态的调度器与一个包含启用定时规则（显式 cron 与显式时区）的新 Agent 定义，**When** 调用单个 Agent 运行时定时注册，**Then** 底层定时触发器收到与配置完全一致的 cron 表达式、显式时区与任务信息，且内部句柄表中留存了该任务的活动注册句柄。
2. **Given** 一个包含多条定时规则的 Agent（含启用与禁用条目），**When** 分别通过启动初始化与运行时单 Agent 注册处理，**Then** 两条路径遵循完全一致的启用筛选、持久态对账与句柄登记语义，禁用任务不登记活动定时句柄。
3. **Given** 一个不含任何定时规则的 Agent，**When** 调用运行时单 Agent 注册，**Then** 操作正常完成、不产生多余句柄，也不影响已有其他 Agent 的定时任务。

---

### User Story 3 - Skill 所需工具与 Agent 授权工具的一致性告警（Priority: P1）

业务方在 Agent 目录中编写 `AGENT.md` 或 `skills/*.md` 子指令并声明 `required_tools` 时，如果某个所需工具没有在 Agent 的 `tools` 白名单中授予，系统在加载或运行时注册该 Agent 时必须发出明确、可观测的一致性告警（包含 Agent 名称、来源文件及缺失工具列表），避免 Agent 运行到一半才发现无权调用工具；同时遵循最小权限原则，系统只告警不自动放宽工具授权，也不因告警而阻断合法 Agent 加载。

**Why this priority**: “Skill 是给 LLM 看的任务指令，Profile/frontmatter 控制实际工具权限”是本节关键边界；不一致时静默放过会导致运行期才暴露低级配置疏漏。

**Independent Test**: 离线运行核心模块的 `SkillConsistencyTest`，验证当 `required_tools` 包含未在 Agent `tools` 中授权的工具时产生明确告警，而当所有 `required_tools` 均已授权时不产生告警。

**Acceptance Scenarios**:

1. **Given** 一个 Agent 目录，其 `skills/*.md` 子指令（或 `AGENT.md`）frontmatter 声明了 `required_tools: [notify, http_get]`，而该 Agent 的 `tools` 仅授权了 `[notify]`，**When** 加载或运行时注册该 Agent，**Then** 系统输出明确的一致性告警（指明 Agent 名称、缺失工具 `http_get` 及对应 Skill 来源），且该 Agent 的实际授权工具集合仍严格保持为 `[notify]`。
2. **Given** 一个 Agent 目录，其所有声明的 `required_tools` 均包含在 Agent 的 `tools` 列表中（或未声明 `required_tools`），**When** 加载或运行时注册该 Agent，**Then** 不产生工具缺失告警。
3. **Given** 一个包含多个 `skills/*.md` 文件的 Agent 目录，其中部分文件缺工具、部分完整，**When** 加载或运行时注册该 Agent，**Then** 系统准确报告所有缺失工具的来源文件与工具名，且对不含 frontmatter 的纯正文子指令文件安全兼容不报错。

---

### User Story 4 - `daily-greeting` 声明式示例 Agent、测试分组同步与课件修订建议（Priority: P2）

学习者与维护者需要一份开箱即用的 `daily-greeting` 声明式 Agent 示例目录作为“零 Java 代码定义一个会自己跑的业务 Agent”的参照物，同时保持仓库测试分组门禁一致、前序所有节零回归，并获得一份清晰对照第 29 节课件与现行单目录架构的修订建议文档。

**Why this priority**: 示例目录是手动路径与人工验收的直接参照物；修订建议确保课件口径与生产架构保持透明可追溯。

**Independent Test**: 使用现行 `AgentDefinitionReader` 直接解析 `examples/agents/daily-greeting/AGENT.md` 通过结构与一致性校验；运行全量门禁与前序节测试全部通过。

**Acceptance Scenarios**:

1. **Given** 仓库中的 `examples/agents/daily-greeting/` 示例目录，**When** 由现行定义读取器与一致性检查加载，**Then** 该示例满足 `schema_version: 1` 规范、仅声明最小权限工具 `notify`、配置了晨间定时规则与环境变量占位符（无明文密钥）、且 `required_tools` 与 `tools` 完全一致无告警。
2. **Given** 新增的三个核心验收测试类与示例目录，**When** 登记入测试分组清单并运行全量验证门禁，**Then** 全量测试、静态检查、安全扫描及前序第 16~26 节全部测试零回归通过。
3. **Given** 第 29 节课件修订建议文档，**When** 对照本节所有保留偏差、真实代码定位、测试映射与剩余人工验收项，**Then** 每一项偏差均有明确依据与文件路径可查。

---

### Edge Cases

- **并发注册与读取安全**：运行态目录在并发读取与运行时注册并存时必须线程安全，不抛出并发修改异常，也不暴露半初始化状态。
- **非法定义回滚隔离**：运行时注册传入非法定义（或覆盖已有同名 Agent 但新定义非法）时，必须拒绝并保持原有已注册 Agent 条目完好无损。
- **子指令文件安全边界**：扫描 Agent 目录下的 `skills/*.md` 检查 `required_tools` 时，必须忽略符号链接或越出该 Agent 目录的路径，防止目录穿越；超过大小限制或格式损坏的 frontmatter 按安全降级/明确错误或告警处理，不得崩溃整个加载流程。
- **重复注册同一 Agent 的定时任务**：若对已注册过定时任务的 Agent 再次调用运行时定时注册，新定义需平滑更新调度定义与定时器句柄，不泄漏旧的定时句柄。
- **非自动调度模式（`automatic = false`）**：在未开启自动定时调度的运行模式下，运行时注册定时任务仍需更新调度定义与持久态，但不启动后台定时触发器（与启动路径行为一致）。
- **凭证安全**：示例 `daily-greeting` 及全部测试夹具中绝不出现明文 Webhook URL 或 API Key，统一使用环境变量占位符（如 `${TEAM_WEBHOOK_URL}`）。

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: 系统 MUST 保持单目录自足的声明式 Agent 模型（`.oryxos/agents/<name>/AGENT.md` + 可选 `skills/*.md`），明确 Agent 正文与子指令属于上下文输入、不注册为可执行工具；不恢复已取消的 `.oryxos/profiles/` 目录与独立全局 `.oryxos/skills/` 机制。
- **FR-002**: 核心 Agent 注册目录 MUST 提供线程安全的运行时注册能力，能够按定义对象或 Agent 目录文件完成单个 Agent 的校验与注册，注册成功后立即对外可见可查；运行时注册与启动扫描加载 MUST 复用同一套解析与校验逻辑，确保非法定义在两条路径下抛出完全一致的错误类型与错误消息，且校验失败时不破坏已有已注册条目。
- **FR-003**: 核心定时调度协调器 MUST 提供面向单个 Agent 的运行时定时注册能力，与启动批量初始化复用同一段注册与句柄登记逻辑；注册后 MUST 将配置中的 cron 表达式、显式时区与任务信息传递给底层定时端口，并在内部句柄表中留存活动注册句柄，为后续注销与更新提供基础；同时核心模块保持零框架依赖。
- **FR-004**: 系统 MUST 在 Agent 加载与运行时注册路径中执行 `required_tools` 一致性检查：解析 Agent 目录内 `skills/*.md` 子指令（以及 `AGENT.md` 可选字段）frontmatter 中的 `required_tools` 列表，与该 Agent 授权的 `tools` 列表比对；凡发现未授权的工具，MUST 输出明确的可观测告警日志（含 Agent 名称、来源文件与缺失工具名），且仅告警不自动授权、不阻断合法 Agent 加载。
- **FR-005**: 仓库 MUST 提供 `daily-greeting` 声明式示例 Agent 目录（`examples/agents/daily-greeting/AGENT.md` 及配套子指令示例），遵循现行配置规范、最小工具权限（仅 `notify`）、显式定时规则与环境变量凭证占位符，且可直接通过现行加载器校验。
- **FR-006**: 系统 MUST 在核心模块落地课件点名的三个验收测试类 `ProfileRegistryRuntimeTest`、`AgentSchedulerRegisterTest`、`SkillConsistencyTest`（英文方法名 + `@DisplayName` 保留课件中文原文），覆盖运行时可见性、启动与运行时校验一致性回归断言、单 Agent 定时注册句柄留存与 cron/时区传递、`required_tools` 缺失告警与完整无告警场景，并同步更新测试分组配置与验证说明。
- **FR-007**: 本次变更 MUST 不新增第三方依赖、不修改数据库表结构、不新增 HTTP 端点（留待第 30 节）、不破坏前序第 16~26 节公共契约与测试，并 MUST 交付第 29 节课件修订建议文档（`specs/015-plugin-agent-runtime/lesson-29-revision.md`）。

### 明确不做（边界）

- 不实现 HTTP 生命周期管理接口（`POST /api/v1/agents` 等），入口留待第 30 节。
- 不实现 Skill 版本管理、Skill 市场或跨 Agent 共享能力库（无 `use_skill`、无全局索引）。
- 不实现 `trigger` 字段的自动解析或工作流引擎（`trigger` 仅作为人机可读说明）。
- 不实现 `.oryxos/agents/` 的实时文件系统监听（`WorkspaceWatcher` 留待第 30 节）。
- 不重复编写“正文无缓存热读”的已有回归测试（已由第 17 节 `ContextLoaderTest` 覆盖）。
- 不新增或升级任何第三方依赖。

### Key Entities *(include if feature involves data)*

- **Agent 声明式目录（Agent Directory）**: 位于工作区 `agents/<name>/` 下的独立目录，包含主定义文件 `AGENT.md`（frontmatter 声明运行配置与工具/定时/通知绑定，正文提供任务指令）及可选的 `skills/*.md` 子指令文件。
- **运行态 Agent 注册条目（Catalog Entry）**: 运行态目录中按 Agent 名称索引的条目，记录可用配置或受控诊断错误，支持启动批量装载与运行时单条注册。
- **定时注册句柄（Schedule Registration Handle）**: 调度协调器按定时任务 ID 留存的活动定时任务句柄，记录该任务与底层定时触发器的绑定关系，用于后续生命周期更新与注销。
- **工具一致性告警（Skill Tool Consistency Warning）**: 描述 Agent 名称、Skill 来源与缺失授权工具列表的诊断结果，用于启动加载与运行时注册阶段的可观测告警。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 合法 Agent 经运行时注册后 100% 在同一次进程内立即通过查询可见，无需重启；非法 Agent 在启动加载与运行时注册两条路径下抛出的错误类型与错误消息 100% 一致。
- **SC-002**: 运行时为单个 Agent 注册定时任务后，100% 启用任务均在句柄表中留存活动注册句柄，且底层定时端口收到的 cron 表达式与显式时区与声明配置 100% 一致。
- **SC-003**: 当 `required_tools` 存在任意未授权工具时，加载与运行时注册路径 100% 产出包含缺失工具名的明确告警日志；当全部工具已授权时误报率为 0%。
- **SC-004**: `daily-greeting` 声明式示例目录零 Java 代码改造即可通过定义校验与一致性检查，且无任何明文凭证。
- **SC-005**: 全量构建门禁（单测、静态规范检查、代码安全检查及前序所有节回归测试）100% 通过，零回归。

## Assumptions

- 第 30 节的 `AgentLifecycleService`、`POST /api/v1/agents` 与 `WorkspaceWatcher` 将直接复用本节立好的运行时注册与单 Agent 定时注册方法，因此本节需保持接口语义简洁清晰、句柄表完整可用。
- 本节不改变第 26 节已有的只读 Web 端点与管理台边界；`daily-greeting` 示例默认在 `examples/agents/` 下作为参照物提供，用户按需复制到自己的工作区 `.oryxos/agents/` 即可运行。
- Agent 目录内 `skills/*.md` 的 `required_tools` 与 `AGENT.md` frontmatter 中可选的 `required_tools` 均视为合法声明来源；未声明时默认为空列表。
