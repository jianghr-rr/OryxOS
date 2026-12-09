# 第 29 节课件修订建议（对齐 TechnicalSolution §11 与现行代码）

本文记录 `docs/第29节：插件化 Agent 用 Skill 定义一个 Agent.md` 与 `docs/TechnicalSolution.md` §11.1~11.2 及仓库现行生产实现之间的全部保留偏差、真实代码定位、验收 harness 映射与剩余人工验收项。

## 1. 保留的架构偏差对照表

| 课件写法（旧版双文件教学示意） | 现行生产实现（已通过开工软门禁确认） | 真实代码/文件定位 |
| --- | --- | --- |
| 两份分离文件：`.oryxos/skills/daily-greeting.md` + `.oryxos/profiles/daily-greeting.yaml` | **单目录自足模型**（TechnicalSolution §11.1、宪章原则 III）：`.oryxos/agents/<name>/AGENT.md`（frontmatter 派生运行配置，正文为任务指令）+ 可选 `skills/*.md` 子指令；`.oryxos/profiles/` 已取消 | `examples/agents/daily-greeting/AGENT.md`、`examples/agents/daily-greeting/skills/greeting-style.md` |
| `ProfileRegistry.register(profile)`、`ProfileLoader`、`ProfileValidationException` | 在既有 `AgentCatalog` 上新增 `register(Path)` 与 `register(AgentProfile)`，与启动 `load(...)`、`AgentDefinitionReader.derive(...)` 复用同一套校验，非法定义统一抛出 `OryxError` | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/AgentCatalog.java`、`AgentDefinitionReader.java` |
| `AgentScheduler.registerProfile(profile)` + `scheduledTasks` 句柄表（直接依赖 Spring `ThreadPoolTaskScheduler`） | 在既有零框架核心类 `ScheduleCoordinator` 上新增 `registerProfile(AgentProfile)`，复用 `store.reconcile(...)` 与 `refreshTimers()`，句柄保存在 `registrations`（包内只读视图 `scheduledTasks()`）；Spring 定时适配留在 `oryxos-boot` 的 `SpringScheduleAdapter` | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/schedule/ScheduleCoordinator.java` |
| Skill `required_tools` 与 Profile `tools` 一致性检查 | 新增包内 `SkillConsistencyChecker`，扫描 `AGENT.md`（可选）及 `skills/*.md` frontmatter 的 `required_tools`，与 `AgentProfile.tools()` 比对并在缺失时输出 SLF4J `WARN` 告警（不越权授予、不阻断合法加载、防符号链接/目录穿越） | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/agent/SkillConsistencyChecker.java` |
| 课件 harness 示例使用中文测试方法名 | 按 `oryxos-lesson-dev` 门禁规范：全部测试方法使用语义等价英文名，并通过 `@DisplayName` 保留课件中文原文 | 见下表 |

## 2. 验收 Harness 测试映射

| 课件测试类 | 真实路径 | 测试分组 | 覆盖守点 |
| --- | --- | --- | --- |
| `ProfileRegistryRuntimeTest` | `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/ProfileRegistryRuntimeTest.java` | `us1-contract` | 运行时注册立即可见；**关键回归** `runtimeRegistrationAndStartupLoad_shareExactSameValidation`（`@DisplayName("运行时注册与启动加载_必须是同一套校验")`）；工具/定时校验一致；非法注册不污染已有条目；重复注册原子更新 |
| `AgentSchedulerRegisterTest` | `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/schedule/AgentSchedulerRegisterTest.java` | `us5-schedules` | `registerProfile` 留存活动句柄且 `cron`/时区与配置一致；禁用任务不登记活动句柄；重复注册关闭旧句柄不泄漏；无定时任务不影响已有句柄 |
| `SkillConsistencyTest` | `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/SkillConsistencyTest.java` | `us1-contract` | `skills/*.md` 与 `AGENT.md` 声明未授权 `required_tools` 时输出明确 WARN 告警且不越权授予；全部授权无告警；`daily-greeting` 示例零告警加载 |

## 3. 建议课件修订要点

1. 将“双文件模型（`.oryxos/skills/` + `.oryxos/profiles/`）”统一修订为 TechnicalSolution §11.1 的“单目录模型（`.oryxos/agents/<name>/AGENT.md` + 可选 `skills/*.md`）”，与第 16~26 节及第 30~31 节口径保持一致。
2. 将示例类名 `ProfileRegistry` / `ProfileLoader` / `AgentScheduler` 标注为教学概念名，并附注仓库生产实现对应 `AgentCatalog` / `AgentDefinitionReader` / `ScheduleCoordinator`。
3. 保留核心设计思想不变：“Skill/正文是给 LLM 看的上下文而非 Tool”、“启动加载与运行时注册必须共用同一段校验/注册代码”、“留存定时句柄为第 30 节更新/注销铺路”。

## 4. 剩余人工验收项（自动化 Harness 之外）

- 将 `examples/agents/daily-greeting/` 复制到实际工作区 `.oryxos/agents/daily-greeting/`（零 Java 代码改动），重启 `oryxos serve` 后确认 `daily-greeting` 出现在 `oryxos profile list` 与 `GET /api/v1/agents` 中。
- 配置真实模型与 `TEAM_WEBHOOK_URL` 并启用定时规则，验证真实到点执行后 Webhook 收到问候且 `llm_calls` / `tool_invocations` 审计留痕。
- 修改 `AGENT.md` 正文问候风格后不重启服务，触发下一轮执行验证正文热读即时生效。
