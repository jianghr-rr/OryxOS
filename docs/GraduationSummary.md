# 企业级 AI 编程实战营毕业总结

一学期的课程结束，把这几个月的实战过程和心得记在这里，留个档。

## 一、背景和报名原因

我是做前端的。报名这期训练营，初衷很简单：想系统学些 AI。

比起只看概念文章或零散试几个工具，我更想跟着一个完整项目，从头到尾搞明白 AI 应用在工程上到底怎么落、Agent 内部是怎么运转的。

## 二、这学期实际做了什么：从零搭起 OryxOS

这学期的主线项目是 **[OryxOS](https://github.com/jianghr-rr/OryxOS)**——一个基于 JDK 21 + Spring Boot 3.5、包含 9 个 Maven 模块的单机版 AI Agent Harness OS。对写惯了前端的我来说，跨栈跑通一整套 Java 多模块工程，一开始心里其实没底，最后能一步步交付出来，很大程度上靠的是课程里拆出来的推进节奏：

1. **先把边界写清楚，再写代码**  
   动手之前先落了三份文档：行业调研（`IndustryResearch.md`）、需求分析（`DemandAnalysis.md`）和技术方案（`TechnicalSolution.md`）。把“单机内核做什么、不做什么”定死，比如执行权留在自实现的 ReAct 循环里，核心模块不绑框架，所有涉外 IO 必须先过白名单再落审计。

2. **先搭地基和门禁，再填业务**  
   先把 9 个模块（`oryxos-core` / `provider` / `memory` / `tool` / `channel-cli` / `web` / `storage` / `cli` / `boot`）的骨架建起来，把 Spotless、Checkstyle、阿里 P3C、PMD、SpotBugs 和 Find Security Bugs 接进构建流程，配上 SQLite 持久化和测试证据校验。后面不管让 AI 改哪一块，编译、测试、静态扫描过不了就不算完成，心里踏实很多。

3. **按 Spec-Kit 一节一节往前推**  
   每个模块都走 `specify → clarify → plan → tasks → implement`，先定契约和测试，再写实现。一路把五个核心模块和配套能力拼齐了：
   - **Provider**：统一模型调用接口，对接 DeepSeek / Kimi，每次调用都写 `llm_calls`；
   - **ReAct**：自实现 Reason → Act → Observe 循环、`PromptBuilder` / `ContextLoader` 上下文组装，工具执行成败都落 `tool_invocations`；
   - **CLI 与会话**：12 个 CLI 子命令、`SessionManager` 会话隔离与 SQLite 落库；
   - **Memory**：三层记忆门面和 `MEMORY.md` 长期记忆，支持 `save_memory` / `recall_memory`；
   - **Tool / Notify / MCP / Sandbox**：文件、HTTP、Shell、Webhook 通知等内置工具，MCP stdio 扩展，以及应用层白名单沙箱；
   - **定时调度与 Web Service**：CLI、HTTP、定时任务走同一个执行入口，对外提供 REST API 和同源 `/admin/` 管理台；
   - **声明式定义与动态管理**：支持用单目录 `AGENT.md` 定义 Agent，也能通过 `/api/v1/agents` 动态创建、热更新和归档。

4. **用两个真实 Demo 收口**  
   底座跑通后，用两个按点运行的 Demo 把前面的能力串起来验了一遍：
   - `weather-daily`：走 `/api/v1/agents` 接口创建，调 `open-meteo` 查北京天气并推送穿搭建议，也顺手验证了不重启热改 Skill 正文即时生效；
   - `daily-tech-digest`：纯手写目录、零 Java 代码，接上自己写的零依赖 RSS MCP 兜底脚本（`news-mcp.py`），结合写进 `MEMORY.md` 的偏好整理科技日报并推送。

到收尾时，仓库一共合了 **21 个 PR** 到 `main`，沉淀了 **462 项自动化验证用例**，也产出了可执行 fat JAR 和面向干净环境的快速开始文档（`README.md`）。

## 三、几点真实收获

- **换了个视角看“跨栈”**  
  作为前端，以前看后端多模块、JPA、静态安全扫描，总觉得门槛不低。这学期做完发现，只要需求边界、接口契约和自动化门禁立住了，借助 AI 编程完全能把不熟悉的后端工程跑通、测透。工程师真正值钱的地方，越来越集中在拆解问题、定边界和做验收上。
- **把 Agent 的黑盒拆开了**  
  亲手写过一遍 Provider、ReAct、Memory、Tool/MCP、Sandbox 和审计之后，对 Agent 怎么工作有了具体抓手：指令进上下文，工具管执行，底座管权限和留痕。以后在前端做 AI 交互、接 `/api/v1/**` 和 `/admin/` 这类管理界面时，前后端怎么对齐状态、错误码和审计记录，思路清楚了很多。
- **习惯了“先写清，再让 AI 写”**  
  以前让 AI 写代码容易来回返工，现在更习惯先写清规格和验收点，小步推进、跑完门禁再往下走。安全上也养成了红线意识——密钥走环境变量不落明文、外部请求走白名单、工具失败老实暴露不硬报成功。

## 四、一点小建议

课程的工程深度和节奏都很扎实。如果给后面班提一个小建议，可以给非 Java 背景（比如前端或其他语言）的同学补一页简短的“JDK / Maven 常用命令与常见报错速查”，刚开始搭环境和跑测试时会更省时间。

## 五、致谢

感谢老师这一学期的讲授和指导。从整体架构怎么取舍，到每一节怎么用 Spec-Kit 和门禁把质量守住，都很受用。这学期对我来说是一个很扎实的起点，后面继续边做边学。
