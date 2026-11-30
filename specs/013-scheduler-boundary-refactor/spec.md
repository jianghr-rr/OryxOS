# Feature Specification: 定时任务模块边界对齐与验收 harness（对齐第 25 节课件与技术方案）

**Feature Branch**: `013-lesson25-scheduler-boundary`（规格目录名 `013-scheduler-boundary-refactor`；分支从包含第 24 节交付物的 `012-lesson24-sandbox-boundary` `56e2f5f` 切出）

**Created**: 2026-11-30

**Status**: Draft

**Input**: User description: "第25节需求：定时任务模块——为 Agent 提供不用人推、到点自己干活的第三种触发源（钟推）。背景与价值：CLI 与 Web Service 均为外部实体主动发起的人推触发，而日报、天气播报、告警巡检等场景需要系统按配置的时间规则自动唤醒 Agent，并将定时触发汇入与 CLI/Web 完全相同的执行入口，不改动核心推理循环、工具执行或模型调用逻辑。沿用 008/010/011 的边界对齐模式与本次开工软门禁确认的四项决策：保留既有生产调度契约与零框架核心模块边界，补齐调度异常失败分支的脱敏错误日志，按第 25 节验收 harness 落地课件命名的 AgentSchedulerTest（覆盖注册 cron 与时区、锁占跳过、异常隔离与锁释放二进宫验证、固定调度会话身份与统一入口）及定时适配器时区参数验证，同步 us5-schedules 测试分组并交付第 25 节课件修订建议。"

## 背景与现状（规格输入）

本规格覆盖 OryxOS 的 **定时任务触发边界（配置驱动的动态 cron 注册、显式时区传递、单实例进程内按任务防重叠锁、失败隔离与锁释放、脱敏失败日志与统一 Agent 执行入口汇入）**，是一次**保持既有生产契约与外部可观察行为不变**的边界对齐、可观测性补齐与验收 harness 落地。

输入是仓库内 `docs/第25节：定时任务模块 原理解析、实现与代码讲解.md`（下称“课件”）、`docs/TechnicalSolution.md`（§8.5、§10）与 2026-11-30 当前检出的代码。课件是教学示意，凡与已确认宪章 v1.0.0、既有生产契约及本次维护者软门禁确认结论冲突处，以后者为准（见“保留的偏差与已确认决策”）。

### 课件原则与当前代码对照

| 课件 / 技术方案要求 | 当前实现 | 结论 |
| --- | --- | --- |
| 第三种触发源（钟推），职责划窄：到点只负责拿锁、拼消息、交给与 CLI/Web 相同的统一 Agent 执行入口，不膨胀为工作流引擎，不改推理循环与工具执行 | 调度协调器按配置定时触发后构造统一执行请求，直接进入与 CLI/Web 相同的 `AgentService` 入口，推理、工具与审计路径完全复用 | 已满足；需在 `AgentSchedulerTest` 中以独立单测直接验证 |
| 坑一（配置驱动、动态注册）：cron 表达式、时区与触发消息在 Agent 定义文件的 `schedules` 段声明，启动时动态扫描注册，不写死在代码注解里 | Agent 定义读取器已解析 `AGENT.md` frontmatter 的 `schedules` 段并做语法与边界校验，装配层扫描可用 Agent 派生不可变调度定义并在启动时动态注册 | 已满足；需在 `AgentSchedulerTest` 验证启动注册只登记已启用且配置存在的任务 |
| 坑二（进程内本地锁防重叠）：单实例按任务 ID 持有一把进程内本地锁，上一次未跑完时本次触发直接跳过、不排队、不堆积 | 调度协调器按任务 ID 维护进程内可重入准入锁与在途忙碌集合，任一被占用时直接记录 `SKIPPED_OVERLAP` 并跳过，不调用 `AgentService` | 已满足；**缺课件命名的 `AgentSchedulerTest` 原样落地“上一次还没跑完_本次触发直接跳过”核心回归测试** |
| 坑三（失败隔离 + 不留死锁 + 不悄悄失败）：单次任务执行抛异常不得拖垮调度器或阻塞后续触发，锁必须在 `finally` 释放，失败需有可见错误记录且审计链路照常工作 | 调度协调器捕获非记录类执行异常后释放忙碌标记、记录 `FAILED` 事件并在 `finally` 释放锁、不外抛；**但异常分支缺少显式脱敏错误日志** | **需补齐：在调度失败捕获分支补充脱敏错误日志，并在 `AgentSchedulerTest` 原样落地“任务抛异常_不外抛且锁必须被释放”二进宫回归测试** |
| 坑四（显式时区）：注册定时触发器时显式传入配置时区，不让服务器默认时区替用户做主 | 调度定义携带显式 `ZoneId`，定时适配器使用 `CronTrigger(cron, timezone)` 计算触发时刻，已在 `TZ=UTC` 进程下验证 `Asia/Shanghai` 生效 | 已满足；**需在 `AgentSchedulerTest` 验证注册参数完整携带 cron 与显式时区，并在适配层单测验证 `CronTrigger` 参数传递** |
| 验收 harness：`AgentSchedulerTest` 位于核心模块，覆盖 4 个守点与 2 个核心回归测试 | 核心模块尚无任何调度单测类（现行调度测试全在启动模块的 `ScheduleIntegrationTest` 与存储模块的 `ScheduleStorageContractTest`） | **可定位性不足，需在核心模块新增 `AgentSchedulerTest` 并纳入 `us5-schedules` 测试分组** |

### 保留的偏差与已确认决策（不按课件教学版改动）

| 课件写法 | 保留的已确认依据 |
| --- | --- |
| 核心调度类名为 `AgentScheduler`（含 `registerAll`/`runOnce`/`lockFor`，直接依赖 Spring `ThreadPoolTaskScheduler` 与 `CronTrigger`），配置类名为 `ScheduleConfig` | **维护者已确认沿用 008/010/011 边界对齐模式**：保留既有生产调度类 `ScheduleCoordinator`、不可变配置快照 `ScheduleDefinition`、Agent 级声明 `AgentProfile.Schedule` 及定时端口 `ScheduleTimer`；保持核心模块零 Spring 依赖，Spring `ThreadPoolTaskScheduler` + `CronTrigger` 保留在启动模块的 `SpringScheduleAdapter` 中，不新建重复的对外调度类型 |
| 定时触发的会话身份三元组为 `("scheduler", "scheduler", profileName)`，同一 Agent 的历次定时触发复用同一个 Session | **维护者已确认保留现行生产契约**：自动定时触发固定使用渠道 `"scheduler"` 与系统用户标识 `ScheduleCoordinator.SYSTEM_USER`（`"oryxos-scheduler"`）配目标 Agent 名；每次定时触发经由统一入口创建独立一次性会话（`ONE_SHOT`，执行结算后归档），避免跨周期长历史污染且与既有 `us5-schedules` 契约测试保持 100% 兼容 |
| 单条 schedule 配置可独立声明任意 `zone`，不强制与工作区时区一致 | **维护者已确认保留现行工作区一致时区约束**：每条 schedule 显式携带 `ZoneId` 并传给 `CronTrigger`（绝不退化为服务器默认时区），缺省继承工作区时区，且启动校验要求与工作区统一时区一致、不匹配时仅隔离该 Agent |
| 定时任务状态持久化（`scheduled_tasks`/`task_executions`）与管理端点延后至第 28 节 | 现行仓库在 spec 001 中已具备完整的 `ScheduleStore` / `JpaScheduleStore` 与 `/api/v1/schedules` 控制端点；本节不回退既有能力，聚焦对齐第 25 节边界、补齐失败日志与核心验收 harness |
| 验收测试使用中文测试方法名与 `AgentScheduler.runOnce`/`lockFor` 直接调用 | 按 `oryxos-lesson-dev` 门禁规范：全部测试方法名采用语义等价的英文名，并通过 `@DisplayName` 保留课件中文原文；测试直接针对生产调度核心行为，不引入额外生产依赖 |

## User Scenarios & Testing *(mandatory)*

### User Story 1 - 核心调度验收 harness：防重叠跳过、异常隔离与锁释放、配置与时区传递、固定身份入口（Priority: P1）

平台维护者与学员需要在核心模块中拥有可直接按第 25 节课件定位的独立单测套件 `AgentSchedulerTest`，无需等待真实系统时钟流逝，即可快速、确定性地验证定时任务模块的四个核心坑点：动态注册携带配置的 cron 表达式与显式时区、上一次未跑完时本次触发直接跳过不排队、单次触发抛异常时不外抛且锁在 `finally` 中可靠释放（二次触发可正常进入）、以及定时触发固定携带调度身份进入与 CLI/Web 统一的 Agent 执行入口。

**Why this priority**: 课件将“防重叠直接跳过”与“异常不外抛且锁必须释放（二进宫断言）”定为定时任务模块最值钱的两条防线；将四项守点固化在核心模块的快速离线单测中，能够在秒级捕获调度逻辑回归，且与课件验收 harness 一一对应。

**Independent Test**: 离线运行核心模块的 `AgentSchedulerTest`，不启动 Spring 容器、不等待真实 cron 时钟，全部用例在毫秒级完成并 100% 通过。

**Acceptance Scenarios**:

1. **Given** 一个包含显式 cron 表达式与显式时区的启用定时任务配置，**When** 调度器执行启动初始化注册，**Then** 定时注册端口收到的注册参数准确包含配置中的 cron 表达式、显式时区与触发消息，未启用任务不被注册。
2. **Given** 某个定时任务的上一次执行仍持有该任务锁（仍在执行中），**When** 同一个任务再次被触发，**Then** 本次触发立即跳过并记录重叠跳过状态，不排队等待、不再次调用统一 Agent 执行入口，且其他不同任务 ID 的触发不受阻塞。
3. **Given** 统一 Agent 执行入口在某次定时触发时抛出运行时异常，**When** 调度器执行本次触发并随后再次触发同一任务，**Then** 第一次触发不向外抛出异常、记录失败状态并可靠释放任务锁，第二次触发能够正常获取锁并再次进入统一 Agent 执行入口（调用总次数为 2），不发生永久死锁。
4. **Given** 一个有效的启用定时任务，**When** 调度器连续触发两次定时执行（每次在前一次结束后触发），**Then** 两次触发均通过统一 Agent 执行入口调度，且每次请求都固定携带调度渠道 `"scheduler"`、调度系统用户 `"oryxos-scheduler"` 与目标 Agent 名称。

---

### User Story 2 - 调度失败脱敏日志观测与定时适配器时区参数验证（Priority: P1）

当某次定时任务在派发或执行阶段发生非记录类异常时，系统不能悄悄吞掉异常毫无日志踪迹，必须输出一条包含任务标识与错误分类、且经过脱敏（不含凭据或任务私密内容）的错误日志，同时保持调度器存活；并且真实定时适配器必须把配置中的 cron 表达式与显式时区原样传递给底层定时触发器，不受运行主机系统时区影响。

**Why this priority**: 课件坑三明确强调“失败不能悄悄没声音”，坑四明确强调“不能让服务器时区替用户做主”；在既有生产实现中，异常分支仅落库事件但缺少错误日志，补齐脱敏日志与适配层时区回归验证能闭环这两条运维与教学底线。

**Independent Test**: 在单测中捕获调度器日志输出验证异常时写出脱敏错误日志且不含敏感配置/密钥；通过定时适配器单测验证 `CronTrigger` 使用显式时区而非宿主默认时区计算下一次触发时刻。

**Acceptance Scenarios**:

1. **Given** 定时任务在触发派发阶段遭遇非记录类运行时异常（异常消息可能包含敏感文本），**When** 调度器捕获该异常进行失败隔离，**Then** 系统记录脱敏后的错误日志（包含任务 ID 与安全错误分类、不包含明文凭据或原始任务私密文本）、将任务标记为失败事件、释放任务锁且不拖垮调度器。
2. **Given** 调度器在记录持久层本身出现故障（`RECORDING_FAILURE`）时，**When** 尝试派发定时任务，**Then** 调度器仍遵循既有安全停机契约向上抛出记录失败错误并释放忙碌标记与任务锁，不静默吞掉审计故障。
3. **Given** 定时适配器收到带显式时区（如 `Asia/Shanghai`）与 cron 表达式的调度定义，**When** 在与目标时区不同的参考时钟下注册并计算下一次触发时间，**Then** 触发器严格按配置中的显式时区计算触发时刻，而非宿主系统默认时区。

---

### User Story 3 - 测试分组同步、前序零回归与第 25 节课件修订建议（Priority: P2）

维护者与学员在完成第 25 节边界对齐后，需要确保新增的核心调度单测与适配层测试纳入 `us5-schedules` 测试分组、全量构建门禁与前序第 16~24 节全部测试零回归，并且在一份第 25 节课件修订建议文档中清楚查到课件写法与现行生产实现之间的每一处保留偏差、真实代码定位、测试映射与剩余人工验收项。

**Why this priority**: 保持 `test-groups.json` 门禁计数零偏差、质量基线只减不增、以及教学课件与生产实现口径透明，为第 26 节 Web Service 与第 28 节定时任务串联验收打好基线。

**Independent Test**: 运行 `us5-schedules` 测试分组、全量构建验证与质量基线缩减检查全部通过；逐项核对第 25 节修订建议文档中的文件路径与测试映射。

**Acceptance Scenarios**:

1. **Given** 新增的核心调度验收测试方法与适配层验证用例，**When** 登记入 `tools/dev/test-groups.json` 的 `us5-schedules` 分组并更新说明文档后执行全量门禁，**Then** 分组登记数量与实测一致，全量测试、静态检查、安全扫描与质量基线检查全部通过。
2. **Given** 第 25 节课件修订建议文档，**When** 对照“保留的偏差”表、验收 harness 映射表与剩余人工验收清单，**Then** 每项偏差均有明确原因与真实代码位置，剩余人工项清晰区分于自动化 harness 已覆盖项。

---

### Edge Cases

- **同一任务重叠触发与不同任务并发隔离**：任务 A 正在执行且持有锁时，任务 A 的再次触发必须立即跳过，但任务 B 的触发必须能够正常获取任务 B 自己的锁并执行，二者互不阻塞。
- **失败发生在锁内但持久化事件也异常时**：即使异常路径内部出现次级异常，任务准入锁也必须在 `finally` 中释放，绝不遗留死锁。
- **记录失败（`RECORDING_FAILURE`）与普通执行失败的区分**：普通运行时异常与非记录类业务错误隔离为 `FAILED` 事件并记错日志不外抛；持久化审计/记录失败（`RECORDING_FAILURE`）仍按宪章 V 向上传播并暂停运行闸门，避免在失去审计能力后继续静默执行。
- **未启用（`enabled: false`）或配置已移除的任务**：启动初始化时不向定时端口注册触发器；停用中的自动定时触发返回空并跳过执行，不影响手动触发与历史保留。
- **已取消旧回调延迟触发（代际防串扰）**：任务被停用再重新启用后，旧定时注册残留在回调队列中的触发不得再触发执行。
- **空任务列表或 Agent 无 `schedules` 配置**：启动初始化正常完成，注册 0 个定时任务，不影响 CLI 与 Web 触发。
- **日志脱敏边界**：错误日志仅记录 `scheduleId` 与安全错误码/受控消息，不得输出任务消息正文、模型密钥或未脱敏的敏感配置。

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: 系统 MUST 保留既有配置驱动的动态定时任务架构：定时规则声明在 Agent 定义文件的 `schedules` 段（含任务标识、6 位 cron 表达式、显式时区、触发消息、启用状态与预算），启动时动态扫描可用 Agent 注册至定时端口，不采用编译期静态注解写死 cron，且核心模块保持零框架依赖。
- **FR-002**: 调度器 MUST 按任务 ID 维护进程内本地防重叠控制（可重入锁与在途忙碌标记）：同一任务上一次执行尚未完成时，后续触发 MUST 立即跳过并记录重叠跳过状态，不排队、不并发叠加调用统一 Agent 执行入口；不同任务 ID 之间互不阻塞。
- **FR-003**: 调度器在单次定时触发发生普通异常（非 `RECORDING_FAILURE`）时 MUST 实现失败隔离：捕获异常不外抛、记录脱敏错误日志（含任务 ID 与安全错误码、不含敏感信息）、写入失败调度事件，并在 `finally` 中可靠释放任务锁与忙碌标记，确保后续触发可正常进入；同时保留 `RECORDING_FAILURE` 向上传播以守住审计不可丢底线。
- **FR-004**: 自动定时触发 MUST 固定使用统一调度身份（渠道 `"scheduler"`、用户 `"oryxos-scheduler"` 与目标 Agent 名）并进入与 CLI/Web 完全一致的统一 `AgentService` 执行入口，每次触发复用完整的推理循环、工具执行、沙箱校验与 `llm_calls`/`tool_invocations` 审计链路，不单独分支审计逻辑；保持既有单次触发独立 `ONE_SHOT` 会话契约不变。
- **FR-005**: 定时触发注册 MUST 将配置中的 cron 表达式与显式时区传递给定时触发器（`CronTrigger(cron, timezone)`），确保触发时刻由显式配置时区决定而非宿主机系统时区，同时保持既有“单条 schedule 时区须匹配工作区统一时区”的校验约束。
- **FR-006**: 系统 MUST 在核心模块落地课件命名的验收 harness 测试类 `AgentSchedulerTest`（打 `@Tag("us5-schedules")`），覆盖课件表全部四个守点，并将课件写出代码的两个核心回归断言原样落地（全部测试方法使用语义等价英文名并通过 `@DisplayName` 保留课件中文原文）：① 注册时向定时端口传递配置的 cron 与显式时区（且仅注册启用任务）；② 上一次未跑完时本次触发直接跳过、不调用执行入口（含不同任务互不阻塞）；③ 任务抛异常时不外抛、写出错误日志且锁在 `finally` 释放（二次触发成功进入执行入口）；④ 固定调度身份三元组进入统一 `AgentService` 入口；并在启动模块补齐 `SpringScheduleAdapter` 显式时区 `CronTrigger` 参数单测（或直接验证）。
- **FR-007**: 新增测试类与新增方法 MUST 登记入 `tools/dev/test-groups.json` 的 `us5-schedules` 分组，同步更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md`，保持测试分组计数零偏差、前序第 16~24 节全部测试零回归、质量基线只减不增、零新增第三方依赖。
- **FR-008**: 本次变更 MUST 不修改前序第 16~24 节的公共接口与数据库表结构，并 MUST 交付第 25 节课件修订建议文档（`specs/013-scheduler-boundary-refactor/lesson-25-revision.md`），完整记录全部保留偏差、真实代码定位、测试映射与剩余人工验收项。

### 明确不做（边界）

- 不实现多实例部署下的分布式调度协调（选主、分布式锁、租约），放到扩展阶段与“状态外置、走向分布式”一起解决。
- 不实现定时任务失败后的自动重试策略或“连续失败 N 次自动告警”。
- 不在核心模块引入 Spring 框架依赖，不新增重复的 `AgentScheduler` / `ScheduleConfig` 公开生产类型，不改动既有数据库表结构或 REST 端点路径。
- 不修改既有调度身份（`"oryxos-scheduler"`）、`ONE_SHOT` 会话生命周期或工作区统一时区校验契约。
- 不新增或升级任何第三方依赖。

### Key Entities *(include if feature involves data)*

- **调度配置定义（ScheduleDefinition / AgentProfile.Schedule）**: 启动时从 `AGENT.md` frontmatter `schedules` 派生的不可变任务规则快照，包含全局唯一任务 ID（`<agent>:<localId>`）、目标 Agent 名、6 位 cron 表达式、显式时区 `ZoneId`、触发消息、初始启用标记与单次执行时长上限。
- **调度协调器（ScheduleCoordinator）**: 核心模块中负责定时任务注册编排、按任务 ID 防重叠锁控、失败隔离与脱敏错误日志记录、以及将触发汇入统一 `AgentService` 入口的调度核心。
- **定时端口与适配器（ScheduleTimer / SpringScheduleAdapter）**: 隔离核心模块与 Spring 调度框架的端口及实现，负责将 `ScheduleDefinition` 的 cron 表达式与显式 `ZoneId` 绑定为 `CronTrigger` 并注册进 `ThreadPoolTaskScheduler`。
- **调度状态与执行事件（ScheduleState / ScheduleEvent）**: 既有持久化状态与触发记录模型，追踪任务启用态、定义摘要与每次触发结果（`DISPATCHED`、`SKIPPED_OVERLAP`、`SKIPPED_PAUSED`、`FAILED`）。

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 核心模块存在非空验收测试类 `AgentSchedulerTest` 且 100% 通过，完整覆盖注册 cron+时区参数、重叠触发直接跳过、异常不外抛且锁在 `finally` 释放（二进宫调用计数为 2）、脱敏错误日志以及固定调度身份进入统一执行入口。
- **SC-002**: 定时适配器显式时区与 cron 触发计算验证 100% 通过，确认触发时刻严格遵循配置时区而非宿主机默认时区。
- **SC-003**: `us5-schedules` 分组测试（含原有 `ScheduleIntegrationTest` 与 `ScheduleStorageContractTest` 全部用例及本次新增用例）100% 通过，且测试分组登记数量与实测数量零偏差。
- **SC-004**: 前序第 16~24 节全部回归测试与全量工程构建门禁（`./tools/dev/mvnw -B -ntp clean verify` 与 `./tools/dev/quality-baseline --check-shrink origin/main` 或对照 `012-lesson24-sandbox-boundary` 基线）100% 通过，零新增依赖、零新增静态检查/安全基线告警。
- **SC-005**: 第 25 节课件修订建议文档完整记录三项已确认保留偏差、真实代码定位、测试映射与剩余人工验收项（真实每分钟 cron 等待到点触发验库、改 cron 重启免编译生效、端到端预演）。

## Assumptions

- 前序第 16、17、18、19、20、22、24 节交付的 Provider、ReAct、CLI/Session、Notify、Tool、Memory 与 Sandbox 均已在当前切出基线（`012-lesson24-sandbox-boundary`）上全部就位。
- 维护者已在开工软门禁阶段明确确认全部四项决策：沿用 008/010/011 边界对齐模式保留既有生产调度类与零 Spring 核心模块边界、保留 `("scheduler", "oryxos-scheduler", agentName)` + `ONE_SHOT` 会话契约、保留工作区统一显式时区约束、从 `012-lesson24-sandbox-boundary` 切出 `013-lesson25-scheduler-boundary`。
- 真实等待每分钟 cron 到点触发并在真实模型/SQLite 环境下体感验证免编译改配置重启生效属于课件第五部分定义的人工验收项；自动化 harness 通过可控 `ScheduleTimer` 替身、确定性时钟与本地集成测试完成快速、可重复的回归判卷。
