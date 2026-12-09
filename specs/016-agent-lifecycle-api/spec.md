# Feature Specification: Web Service 动态管理 Agent（对齐第 30 节课件与技术方案 §11.3~11.4）

**Feature Branch**: `016-lesson30-agent-lifecycle`（规格目录 `specs/016-agent-lifecycle-api`；从包含第 29 节交付物的 `015-lesson29-plugin-agent` 切出）

**Created**: 2026-12-09

**Status**: Draft

**Input**: User description: "第30节需求：Web Service 动态管理 Agent——通过 REST 接口把 Agent 作为对外资源进行创建、查询、更新与归档删除，一次调用即可让新 Agent 立刻可用并按计划自动运行，全程免重启；同时为管理台补齐 Agent 增删改查管理能力。遵循开工软门禁已确认的四项决策：延续第 29 节单目录自足模型（.oryxos/agents/<name>/AGENT.md，删除时归档整个目录至 .oryxos/archive/）、严格对齐第 30 节课件交付物范围（不含 generate/WorkspaceWatcher/WorkspaceApiController）、复用现行核心与 Web 生产类边界并在现有静态管理台补齐 Agent 管理页。"

## 背景与现状（规格输入）

本规格覆盖 OryxOS 的 **Web Service 动态管理 Agent 能力**，对应 `docs/第30节：Web Service 动态管理 Agent.md`（下称“课件”）与 `docs/TechnicalSolution.md`（§7、§10、§11.3~11.4）。凡课件旧版双文件示意与现行单目录架构及本次软门禁确认结论冲突处，均以已确认决策为准：

| 维度 | 课件教学写法 | 已确认的现行架构决策（软门禁确认） |
| --- | --- | --- |
| Agent 存储与归档模型 | 双文件（`.oryxos/skills/<name>.md` + `.oryxos/profiles/<name>.yaml`），删除分别归档至 `.oryxos/archive/` | **延续第 29 节单目录模型**：`.oryxos/agents/<name>/AGENT.md`（frontmatter 派生运行配置，正文为任务指令）；删除时将整个 Agent 目录归档至 `.oryxos/archive/`，不物理删除，保证审计可追溯 |
| 本节交付范围 | CRUD 接口 + 编排回滚 + 定时注销 + 归档 + 管理台 Agent 管理页 | 严格对齐第 30 节课件交付物，不纳入 §11.3 的 `generate` 一句话生成、`WorkspaceWatcher` 实时文件监听与 `WorkspaceApiController` 文件浏览器 |
| 模块与类边界 | `AgentApiController`、`AgentLifecycleService`、`ProfileRegistry`、`AgentScheduler`、`skillStore`/`profileStore` | 复用现行生产类（核心运行态目录、核心定时调度协调器、Web Agent 控制器），在核心模块新增无框架依赖的 `AgentLifecycleService` 与目录存储抽象；验收测试按课件点名落地 `AgentLifecycleServiceTest` 与 `AgentApiControllerTest` |
| 管理台前端形态 | 在原有只读页面之外补齐 Agent 管理（新建/查看/编辑/删除） | 直接在现有原生静态管理台（`oryxos-web/src/main/resources/static/admin/`）的 Agent 视图补齐列表、新建表单、查看详情、编辑与带二次确认的删除能力 |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 通过 API 创建新 Agent 并自动生效运行（Priority: P1）

业务系统或运维人员通过一个统一的创建接口提交 Agent 名称、描述、任务正文、模型提供方、工具白名单、通知渠道及定时规则，系统在一次请求内按顺序完成“冲突与配置校验 → 写盘落目录 → 注册进入运行态目录 → 注册定时任务”。创建成功后无需重启进程，该 Agent 立即可查询、可被调用、到点可自动运行，且其落盘文件格式和运行行为与手工放置 Agent 目录完全一致。若中途任意一步失败，系统自动回滚已写入的文件，绝不在系统中留下“半个 Agent”。

**Why this priority**: 这是本节最核心的业务闭环——把第 29 节已立住的运行时注册与定时注册能力对外暴露成一条完整的原子化编排路径。

**Independent Test**: 通过核心编排单测验证四步严格按序执行、重名冲突在第一步即被拒绝且不写任何文件、注册阶段失败时已写文件被完整回滚且不触发定时注册；通过 Web 接口层测试验证创建接口正常返回与冲突/非法输入返回统一 400 错误响应。

**Acceptance Scenarios**:

1. **Given** 系统中尚不存在名为 `daily-greeting` 的 Agent，且引用的提供方、工具与定时表达式均合法，**When** 调用创建接口提交该 Agent 定义，**Then** 系统按序完成校验、写入工作区 Agent 目录、注册到运行态目录、注册定时任务，返回包含 Agent 完整定义摘要的成功响应，且后续查询与调用立即对该 Agent 生效。
2. **Given** 系统中已存在同名 Agent，**When** 调用创建接口提交相同名称，**Then** 系统在第一步立即以名称冲突错误（HTTP 400 + 统一错误信封）拒绝，不向磁盘写入任何文件，不覆盖或污染已有 Agent。
3. **Given** 请求体中引用了不存在的提供方、未注册的工具、非法定时表达式或缺失必填字段，**When** 调用创建接口，**Then** 系统复用与启动加载完全一致的校验逻辑，返回 HTTP 400 统一错误信封，且工作区不残留新文件。
4. **Given** 创建流程已完成文件落盘，但在后续运行时注册或定时注册阶段发生异常，**When** 异常抛出，**Then** 系统自动清理已写入的 Agent 目录/文件，不注册定时任务，运行态目录中不存在该半成品 Agent，并将原始受控异常向上传播。

---

### User Story 2 - 查询与更新已有 Agent 的定义与定时调度（Priority: P1）

业务系统或运维人员能够列出所有已定义 Agent、按名称查看单个 Agent 的完整定义（含任务说明正文、提供方、工具、通知渠道与定时配置），并在不重启进程的前提下按需更新该 Agent 的任意可变字段（名称不可修改）。若仅修改任务说明正文，覆写文件后下一轮执行即自动生效；若修改模型/工具/通知绑定，重新校验后即时更新运行态目录；若修改定时规则，先注销旧定时句柄再注册新定时句柄，避免新旧定时任务并存重复触发。

**Why this priority**: 动态管理不仅需要“建得出来”，还必须“看得见、改得动”，且更新定时规则时的先注销后注册是防止幽灵定时任务的必要保证。

**Independent Test**: 通过编排单测验证查询已存在/不存在 Agent 的行为、局部更新（仅传需变更字段）保留未传字段、更新定时规则时严格按“先注销旧定时、再注册新定时”顺序执行；通过 Web 接口层测试验证列表、详情、更新端点以及不存在 Agent 返回统一 404 错误响应。

**Acceptance Scenarios**:

1. **Given** 系统中已存在多个 Agent，**When** 调用列表查询或按名称查询接口，**Then** 返回对应 Agent 的定义视图（单查包含任务说明正文与完整配置）；查询不存在的 Agent 名称时返回 HTTP 404 与统一错误信封。
2. **Given** 系统中已存在一个 Agent，**When** 调用更新接口仅提交修改后的任务说明正文或描述，**Then** 未提交的字段保持原值，工作区文件被更新，运行态目录保持最新定义且不重复触发定时重建。
3. **Given** 系统中已存在一个带定时任务的 Agent，**When** 调用更新接口修改其定时规则，**Then** 系统先注销该 Agent 原有的全部定时句柄，再按新配置注册新的定时句柄，旧定时规则不再触发；若更新校验失败，原有配置与运行态定时保持完好。
4. **Given** 请求更新一个不存在的 Agent 名称，**When** 调用更新接口，**Then** 系统返回 HTTP 404 与统一错误信封。

---

### User Story 3 - 安全删除并归档 Agent，保障定时安全与审计连续性（Priority: P1）

运维人员通过删除接口下线不再需要的 Agent 时，系统必须严格按照“先注销定时任务 → 再移出运行态目录 → 最后将整个 Agent 目录移入工作区归档目录（`.oryxos/archive/`）”的顺序执行，不物理删除定义文件。这样既杜绝“索引已删但定时器仍在触发导致运行异常”的竞态窗口，又保留该 Agent 的历史定义文件以配合数据库中的执行与调用审计记录进行追溯。

**Why this priority**: 删除时序错误会引发运行期空指针或任务异常，物理删除则会破坏可追溯审计链；这是本节最关键的时序不变量。

**Independent Test**: 通过核心编排单测使用顺序断言验证删除严格按“注销定时 → 移出运行态目录 → 归档目录”执行；验证归档目录保留原定义且工作区 `agents/<name>` 不再存在；验证删除不存在的 Agent 返回 HTTP 404。

**Acceptance Scenarios**:

1. **Given** 系统中存在一个正在调度的 Agent，**When** 调用删除接口，**Then** 系统先注销该 Agent 的所有活动定时句柄，再将其从运行态目录移除，最后把整个 Agent 目录移至 `.oryxos/archive/` 下的归档位置（保留文件不物理删除）。
2. **Given** 一个 Agent 已被删除归档，**When** 再次查询该 Agent 或尝试执行该 Agent，**Then** 系统返回不存在错误（HTTP 404），同时该 Agent 历史产生过的会话、执行、模型与工具调用审计记录仍可正常查询。
3. **Given** 请求删除一个不存在的 Agent 名称，**When** 调用删除接口，**Then** 系统返回 HTTP 404 与统一错误信封，不影响其他已注册 Agent。

---

### User Story 4 - 管理台补齐 Agent 增删改查管理能力（Priority: P2）

运维人员打开 Web 管理台的“Agent”视图时，除了原有的查看与手动运行之外，还可以在页面上直接新建 Agent（填写名称、描述、任务说明正文、模型提供方、工具、通知渠道与定时配置等）、查看单个 Agent 的完整定义、在线编辑已有 Agent 配置以及在二次确认后删除归档 Agent，全程调用同源 REST API 并展示清晰的成功反馈或错误提示。

**Why this priority**: 解除第 26 节管理台只能看不能管的限制，使完整生命周期闭环在界面上可直接演练验收。

**Independent Test**: 通过前端静态资源与接口契约测试验证管理台页面包含新建、查看定义、编辑、删除（带二次确认）交互入口并指向对应的 `/api/v1/agents` 端点；人工启动服务后可在浏览器走通完整增删改查流程。

**Acceptance Scenarios**:

1. **Given** 运维人员打开管理台 Agent 页面，**When** 点击“新建 Agent”并填写合法配置提交，**Then** 页面调用 `POST /api/v1/agents`，创建成功后刷新列表立即显示新 Agent，并给出成功提示；若后端返回校验错误则清晰呈现错误消息。
2. **Given** Agent 列表中存在已有 Agent，**When** 运维人员点击“查看/编辑”，**Then** 页面调用 `GET /api/v1/agents/{name}` 回填完整定义，修改并保存时调用 `PUT /api/v1/agents/{name}` 并刷新视图。
3. **Given** Agent 列表中存在已有 Agent，**When** 运维人员点击“删除”，**Then** 页面先弹出二次确认提示，仅在用户明确确认后才调用 `DELETE /api/v1/agents/{name}` 并刷新列表；取消确认则不发送删除请求。

---

### Edge Cases

- **名称安全与防目录穿越**：Agent 名称必须严格满足既定小写字母/数字/短横线命名规则（`[a-z0-9][a-z0-9-]{0,63}`），拒绝包含 `..`、`/`、`\` 或空白字符的名称，防止工作区目录穿越。
- **并发与重复删除/更新**：同一 Agent 被并发修改或重复删除时，运行态目录与定时句柄操作保持线程安全，不会残留泄漏的定时任务句柄；二次删除已移除的 Agent 稳定返回 404。
- **同名重复归档**：同一个名称的 Agent 被删除归档后，未来再次创建并再次删除时，归档目标目录命名带时间戳防冲突，不覆盖此前已归档的历史定义。
- **凭证安全**：创建/更新中涉及通知 Webhook 地址或请求头时，延续既有凭证引用机制与日志脱敏规则，不将明文密钥泄露到错误消息、日志或页面提示中。
- **更新失败无脏状态**：更新过程中若新配置校验失败或新文件写入/注册失败，原有 Agent 文件、运行态目录条目及既有定时调度保持完整不变（或回滚恢复原文件）。
- **无定时规则的 Agent**：创建、更新或删除不含任何 `schedules` 的 Agent 时，流程正常完成，不报错、不产生空定时句柄。

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: 系统 MUST 提供针对 Agent 资源的统一 REST 管理端点：`POST /api/v1/agents`（创建）、`GET /api/v1/agents`（列表查询）、`GET /api/v1/agents/{name}`（详情查询）、`PUT /api/v1/agents/{name}`（更新）、`DELETE /api/v1/agents/{name}`（删除归档），与已有的 `POST /api/v1/agents/{name}/invoke` 共存于同一控制器，且全部响应与错误沿用统一响应信封与错误码规范（名称冲突/参数或配置非法返回 HTTP 400，资源不存在返回 HTTP 404）。
- **FR-002**: 系统 MUST 在核心模块提供无框架依赖的生命周期编排服务，统筹 Agent 的创建、查询、更新与删除。创建流程 MUST 严格按序执行：① 存在性与合法性校验（复用与启动加载完全一致的解析/校验规则）→ ② 写入工作区单目录定义（`.oryxos/agents/<name>/AGENT.md`）→ ③ 注册进入运行态目录 → ④ 若含定时规则则注册定时任务；其中第 ② 步之后任意步骤失败 MUST 自动回滚删除已写入的文件/目录，不留半成品 Agent。
- **FR-003**: 核心运行态目录 MUST 补齐存在性检查与按名称移除能力，核心定时调度协调器 MUST 补齐按 Agent 注销定时任务能力（清理并关闭第 29 节留存的活动定时句柄，并同步持久态与内存定义）。
- **FR-004**: 更新流程 MUST 支持局部更新语义（名称从路径获取且不可修改，请求体中所有内容与绑定字段均可选，未传字段沿用当前值）；若定义变更导致配置失效 MUST 拒绝且保持原定义与原调度不受破坏；若定时规则发生变更 MUST 先注销该 Agent 的旧定时句柄再注册新定时句柄。
- **FR-005**: 删除流程 MUST 严格按序执行：① 先注销该 Agent 的全部活动定时句柄 → ② 再从运行态目录移除该 Agent → ③ 最后将整个 Agent 目录移入工作区 `.oryxos/archive/` 归档目录（不物理删除，且归档路径防重名覆盖），确保历史审计记录与定义文件均可追溯。
- **FR-006**: Web 管理台 MUST 在现有静态控制台的 Agent 视图中补齐“Agent 管理”交互能力，包括列表展示、新建 Agent 表单、查看/编辑定义表单及带二次确认的删除操作，所有操作均通过同源 `/api/v1/agents` 端点完成，保持现有零外部构建依赖与内容安全策略（CSP）约束。
- **FR-007**: 系统 MUST 落地课件点名的验收测试套件：`AgentLifecycleServiceTest`（覆盖创建四步顺序、名称冲突拒绝不写文件、注册失败回滚已写文件、删除“注销定时 → 移出索引 → 归档”时序、更新定时先注销后注册）与 `AgentApiControllerTest`（覆盖 CRUD 端点薄转发、冲突/非法 400、不存在 404 及统一错误信封），并同步测试分组与课件修订建议文档（`specs/016-agent-lifecycle-api/lesson-30-revision.md`）。

### 明确不做（边界）

- 不实现认证鉴权（API Key / JWT / RBAC，留待扩展阶段）。
- 不实现 Agent 启用/停用状态位。
- 不实现创建时的干跑测试（dry-run）。
- 不实现 Skill/Agent 内容版本历史管理。
- 不实现技术方案 §11.3 的 `POST /api/v1/agents/generate`（一句话生成草稿）、`WorkspaceWatcher`（实时文件监听）与 `WorkspaceApiController`（工作区文件浏览器）。
- 不新增第三方依赖，不修改现有数据库表结构，不破坏前序第 16~29 节公共契约与测试。

### Key Entities *(include if feature involves data)*

- **Agent 生命周期定义（Agent Definition）**: 以工作区目录 `.oryxos/agents/<name>/AGENT.md` 为唯一真相源，包含唯一标识 `name`、描述 `description`、触发说明 `trigger`、声明依赖工具 `required_tools`、任务说明正文 `skill_content`、模型提供方与模型、授权工具列表、MCP 服务器列表、通知渠道配置与定时规则列表。
- **Agent 创建/更新请求（Create / Update Agent Request）**: 对外 API 接收的结构化输入；创建时要求名称与核心说明字段，绑定项可选（缺省取系统默认）；更新时全部字段可选，仅覆盖传入字段。
- **Agent 归档目录（Archived Agent Directory）**: 位于工作区 `.oryxos/archive/<name>-<timestamp>/` 的只读历史留存目录，用于保存被删除 Agent 的完整定义目录，避免物理删除导致审计断链。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 通过 API 创建一个合法 Agent 后，无需重启服务，100% 立即可通过查询接口与运行态目录查到，其定时任务 100% 登记活动句柄，落盘文件可直接通过启动加载器无差错解析。
- **SC-002**: 创建冲突（重名或非法配置）100% 返回 HTTP 400 统一错误信封且工作区零残留文件；注册阶段注入失败时 100% 自动回滚已写文件且不触发定时注册。
- **SC-003**: 删除 Agent 时 100% 按“先停定时 → 再移索引 → 最后归档”顺序执行，工作区原目录不再存在、`.oryxos/archive/` 完整保留历史定义，且历史审计数据 100% 可查。
- **SC-004**: 更新 Agent 定时规则时 100% 先注销旧句柄再注册新句柄，不出现新旧定时并存；更新不存在或删除不存在的 Agent 100% 返回 HTTP 404 统一错误信封。
- **SC-005**: 全量构建门禁（单测、静态规范检查、代码安全检查及前序第 16~29 节全部回归测试）100% 通过，零回归。

## Assumptions

- 创建请求中若未显式指定 `provider`，系统默认选取工作区配置中的默认可用 Provider 与其默认模型；若未指定 `tools`/`mcp_servers`/`schedules`/`required_tools`，默认为空列表；`schema_version` 固定写为 `1`。
- 定时规则中的时区字段同时兼容课件字段名 `zone` 与现行定义字段名 `timezone`，未传时默认采用工作区配置的业务时区。
- 现有 `GET /api/v1/profiles` 端点继续保留以保证前序契约完全兼容，新增的 `GET /api/v1/agents` 作为 Agent 资源集合的标准列表端点与其和平共存。
- 归档目录 `.oryxos/archive/` 在首次执行删除归档时按需自动创建（并在工作区初始化文档与交付核对中明确落位）。
