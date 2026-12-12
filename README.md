<p align="center">
  <img src="docs/images/logo.svg" alt="OryxOS" width="560" />
</p>

**Java 原生、可私有部署的 AI Agent Harness OS。**

一份配置定义一个 Agent，一个底座运行和管理一群 Agent。

[项目介绍](docs/oryxos.md) · [技术方案](docs/TechnicalSolution.md) · [需求文档](docs/DemandAnalysis.md) · [参与贡献](#参与贡献)

> **项目状态：`v0.1.0` 单机内核已就绪。** 九个 Maven 模块、五大核心能力（Provider / ReAct / Memory / Tool+MCP+Sandbox / Web Service）、12 项 CLI 子命令、定时调度、动态 Agent 生命周期 API（`/api/v1/agents`）与同源管理台（`/admin/`）均已实现并通过本地回归验收；分布式部署与跨节点协作属于后续路线图。

## 简介

OryxOS 面向希望在自己的基础设施上运行 AI Agent 的团队，提供统一的模型接入、推理循环、上下文、记忆、工具执行和审计能力。业务方通过配置与指令定义 Agent，通过工具接入业务系统，共用一套运行底座。

**Agent Harness** 是模型外的运行骨架：它驱动模型思考、调用工具、观察结果，管理每次调用的上下文，并约束和记录执行行为。**Agent Harness OS** 在这个内核之上管理多个 Agent 的生命周期和共享服务，逐步发展到多节点运行与协作。

OryxOS 以 Java 和 Spring 生态为基础，目标以一个可执行 JAR 部署在企业自己的服务器、虚拟机或 Kubernetes 环境中。底层模型协议适配复用成熟组件，核心执行循环由 OryxOS 自己掌控。

## 为什么选择这个方向

- **复用 Java 工程体系**：沿用团队已有的 Spring 应用开发、部署和运维方式，支持原生 Java 工具扩展。
- **统一 Agent 基础设施**：模型、工具、记忆、会话和审计由底座提供，减少每个业务 Agent 的重复建设。
- **掌控部署与数据访问**：由使用方选择存储位置、模型服务和外部工具，支持面向私有环境的部署设计。
- **通过开放协议扩展**：用 MCP 接入工具，远期通过 A2A 对接跨节点 Agent 协作。
- **先跑通完整链路**：先建设单机内核，再依据实际使用需求推进高可用、治理和分布式能力。

OryxOS 专注 Agent 运行和管理。业务流程由 Agent 根据指令与工具动态执行；需要显式工作流时，外部编排系统可通过 REST API 接入。

## 核心能力

以下五项构成首阶段运行时内核的设计范围：

| 能力 | 设计内容 |
| --- | --- |
| **模型接入 · Provider** | 统一模型调用接口，以 Provider 名显式选择模型实例，支持不同厂商及本地推理服务的适配 |
| **推理循环 · ReAct** | 自实现 Reason → Act → Observe 循环，管理工具调用、结果回填、消息历史和最大迭代次数 |
| **记忆 · Memory** | 会话记忆与长期记忆统一访问；默认使用 Markdown 长期记忆，设计可切换 SQLite 或自托管 Mem0 后端 |
| **工具 · Tool** | 文件、Shell、HTTP、记忆、通知等内置工具；通过 MCP 或 Java `@Tool` 扩展，统一执行与审计 |
| **对外服务 · Web Service** | REST API 提供会话管理、Agent 调用、资源查询及健康检查，供不同语言的业务系统集成 |

配套能力包括多个 Agent 同实例运行、CLI 交互、cron 定时触发、工作区管理、工具白名单，以及 Session、模型调用和工具调用的持久化。

## 架构

下面展示单机阶段的目标架构。CLI、HTTP 和定时任务共用同一个执行入口，业务 Agent 由工作区目录定义。

![OryxOS 单机运行时目标架构](docs/images/architecture.svg)

核心设计约束：

- **执行权归 OryxOS**：Spring AI 提供模型协议适配和工具 Schema 生成，自动工具执行关闭，由 ReAct 与工具执行器统一调度。
- **配置与引擎分离**：Agent 指令进入上下文，工具承担实际操作，底座不解析业务流程步骤。
- **审计进入核心链路**：模型和工具调用写入结构化存储，为后续查询和治理保留数据基础。
- **接口支持演进**：模型、记忆、工具和沙箱通过明确的接口接入，逐步扩展实现。

详细设计见 [技术方案](docs/TechnicalSolution.md)。

## 如何定义一个 Agent

设计采用 **一个目录 = 一个 Agent** 的组织方式：

```text
.oryxos/
└── agents/
    └── daily-tech-digest/
        ├── AGENT.md             # YAML frontmatter：运行配置；正文：任务指令
        ├── REFERENCE.md         # 可选的参考资料
        ├── skills/
        │   └── digest-format.md # 可选的子指令
        └── scripts/
            └── fetch_news.py    # 可选的脚本
```

运行时从 `AGENT.md` 派生 Profile，将正文加入 system prompt。子指令和参考资料按需通过文件工具读取，脚本通过 Shell 工具执行。业务方可以只编写指令并复用现成 MCP Server，也可以用任意语言提供 MCP 工具，或用 Java Bean 深度接入已有服务。

首阶段计划用三个场景验证完整链路：

| 场景 | Agent 行为 | 验证重点 |
| --- | --- | --- |
| 每日天气 | 定时查天气，生成穿搭建议并推送 | 模型调用、ReAct、HTTP、通知与审计 |
| 每日科技日报 | 按用户偏好汇总新闻，读取组稿规范并推送 | 长期记忆、按需加载子指令、可选 MCP 接入 |
| 每日 GitHub 日报 | 执行捆绑脚本采集项目数据，整理摘要并推送 | 脚本执行、工具结果回填与定时链路 |

同一个 Agent 应能通过 CLI、REST API 或定时任务触发，复用相同的执行逻辑。

## 30 分钟快速开始（v0.1.0）

需要 **JDK 21**（推荐 JDK 21；`java -version` 与 `./mvnw -version` 应显示正确版本）。仓库附带 Maven Wrapper（固定 Maven **3.9.16**），Spring Boot 固定为 **3.5.16**，Java 编译目标为 21。

### 1. 编译、验证并打包 fat JAR

```bash
# 全量测试 + 静态安全门禁（Spotless / Checkstyle / P3C / SpotBugs / FindSecBugs / PMD）
./mvnw clean verify

# 产出可执行 fat JAR（位于 oryxos-boot/target/oryxos-boot-1.0.0-SNAPSHOT.jar）
./mvnw clean package
```

> 个人隔离开发环境也可使用仓库内置包装器 `./tools/dev/mvnw` 与 `./tools/dev/oryxos`（需设置 `ORYXOS_JAVA_HOME` 指向 JDK 21，详见 [CLI 使用文档](docs/CliGuide.md)）。

### 2. 初始化工作区并配置凭证与白名单

```bash
# 初始化默认工作区（当前目录 .oryxos/，也可用 --root <dir> 指定）
java -jar oryxos-boot/target/oryxos-boot-1.0.0-SNAPSHOT.jar init

# 通过环境变量注入模型密钥与团队通知 Webhook（严禁写入 Agent 文件或提交仓库）
export DEEPSEEK_API_KEY="sk-your-deepseek-key"
export TEAM_WEBHOOK_URL="https://your-im-webhook-host/hook/xxx"
```

编辑 `.oryxos/runtime.yaml`（可参考 [examples/runtime.example.yaml](examples/runtime.example.yaml)）：
1. 在 `providers:` 中配置 `deepseek`（或启用注释掉的 `kimi`）；
2. 在 `tools.http.allowed_targets:` 中放行天气数据源与通知域名：
   ```yaml
   tools:
     http:
       allowed_targets:
         - {scheme: https, host: api.open-meteo.com, port: 443}
         - {scheme: https, host: your-im-webhook-host, port: 443}
   ```

### 3. 启动服务

```bash
# 启动 REST API、定时调度与同源管理台（默认 127.0.0.1:8080，可用 SERVER_PORT=8081 改端口）
java -jar oryxos-boot/target/oryxos-boot-1.0.0-SNAPSHOT.jar serve
```

浏览器打开管理台 `http://127.0.0.1:8080/admin/` 或 OpenAPI 文档 `http://127.0.0.1:8080/swagger-ui/index.html`。

### 4. Demo 一：每日天气 Agent（API / 管理台动态创建）

使用 [examples/api/weather-daily.request.json](examples/api/weather-daily.request.json) 通过 REST API（或在管理台 **Agent → 新建** 表单）创建 `weather-daily`（免 API key 调用 `api.open-meteo.com`，每天 08:00 推送北京天气与穿搭建议）：

```bash
# 1) API 创建 Agent（落盘至 .oryxos/agents/weather-daily/AGENT.md 并立即注册定时任务）
curl -X POST http://127.0.0.1:8080/api/v1/agents \
  -H 'Content-Type: application/json' \
  -d @examples/api/weather-daily.request.json

# 2) 先人推补跑一次验证链路（与钟推复用同一 AgentService 入口）
curl -X POST http://127.0.0.1:8080/api/v1/agents/weather-daily/invoke \
  -H 'Content-Type: application/json' \
  -d '{"content":"到点了，按你的技能说明执行。"}'

# 3) 热更新 Skill 正文（不重启，下次触发立即生效）
curl -X PUT http://127.0.0.1:8080/api/v1/agents/weather-daily \
  -H 'Content-Type: application/json' \
  -d '{"skill_content":"你是天气助手。被触发时查北京天气、给穿搭建议，并在建议里加一句今日宜忌，然后调用 notify 发送。"}'
```

### 5. Demo 二：每日科技日报 Agent（手写文件 + RSS MCP + 长期记忆，零 Java 代码）

```bash
# 1) 复制示例 Agent 目录（AGENT.md + 按需读取的 skills/digest-format.md）
cp -R examples/agents/daily-tech-digest .oryxos/agents/

# 2) 配置新闻 MCP（可直接复用仓库自带零依赖 RSS 兜底服务 examples/mcp/news-mcp.py）
cp examples/mcp_servers.example.yaml .oryxos/mcp_servers.yaml
# 将 command 设为 /usr/bin/python3，args 设为 ["<仓库绝对路径>/examples/mcp/news-mcp.py"]

# 3) 重启 serve 后确认 MCP 工具在册
curl http://127.0.0.1:8080/api/v1/tools

# 4) 种一条偏好进长期记忆（写入 .oryxos/memory/MEMORY.md）
curl -X POST http://127.0.0.1:8080/api/v1/agents/daily-tech-digest/invoke \
  -H 'Content-Type: application/json' \
  -d '{"content":"以后帮我关注科技新闻的话，我更关注 AI 和芯片方向。"}'

# 5) 触发一次日报，核对 AI/芯片条目优先排列与 /api/v1/sessions/{id} 审计记录
curl -X POST http://127.0.0.1:8080/api/v1/agents/daily-tech-digest/invoke \
  -H 'Content-Type: application/json' \
  -d '{"content":"到点了，按已保存的关注偏好整理今日科技日报并发送。"}'
```

更多示例说明与离线回环验收命令见 [examples/README.md](examples/README.md) 和 [CLI 使用文档](docs/CliGuide.md)。

## 工程结构

```text
OryxOS/
├── pom.xml                  # 父 POM：模块聚合、版本与构建约束
├── mvnw / mvnw.cmd          # Maven Wrapper
├── oryxos-core/             # 核心模型、契约与运行时
├── oryxos-provider/         # 模型适配
├── oryxos-memory/           # 记忆门面与后端
├── oryxos-tool/             # 工具、MCP 与沙箱
├── oryxos-channel-cli/      # CLI 输入输出适配
├── oryxos-web/              # REST 接入
├── oryxos-storage/          # 持久化实现
├── oryxos-cli/              # 命令行入口
├── oryxos-boot/             # Spring Boot 装配与可执行 JAR
└── docs/                    # 项目文档与架构图
```

各能力模块依赖 `oryxos-core`，`oryxos-cli` 还依赖 `oryxos-channel-cli`；`oryxos-boot` 聚合其余八个模块。当前只接入启动和 Web 基础依赖，模型、数据库、MCP 与 Picocli 等依赖将在对应能力实现时加入。

## 开始了解项目

### 项目网站

`website/` 提供中英文首页和入门文档，沿用 mq9 网站的布局与视觉风格，内容对应 OryxOS 的定位、架构和当前实现状态。

使用 Node.js 22 或更新版本，在仓库根目录运行：

```bash
npm ci
npm run docs:dev

# 生成静态网站；产物位于 website/.vitepress/dist
npm run docs:build
```

本地默认访问 [http://127.0.0.1:5173/OryxOS/](http://127.0.0.1:5173/OryxOS/)，中文页面位于 `/OryxOS/zh/`。

GitHub Pages 发布目标为 [jianghr-rr.github.io/OryxOS](https://jianghr-rr.github.io/OryxOS/)，无需购买域名。首次发布前，在仓库 **Settings → Pages → Build and deployment → Source** 选择 **GitHub Actions**，Custom domain 留空。相关文件推送到 `main` 后，附带的工作流会构建并发布；也可手动运行 **Deploy website to GitHub Pages**。地址是否可访问取决于工作流是否成功完成，配置文件本身不代表已经上线。

网站结构与维护说明见 [website/README.md](website/README.md)。

### 设计文档

课程使用的 Spec Kit 已按项目配置，固定版本 1.2.5，使用 Claude Code 集成。安装、启动和命令说明见 [Spec Kit 使用指南](tools/spec-kit/README.md)。

建议从以下材料开始：

1. 阅读 [项目介绍](docs/oryxos.md)，了解定位与范围。
2. 阅读 [需求文档](docs/DemandAnalysis.md) 和 [技术方案](docs/TechnicalSolution.md)，了解能力、模块与验收场景。
3. 准备参与开发时，阅读 [开发指南](CLAUDE.md) 与 [AI 编程指南](docs/AiProgrammingGuide.md)。

常用 CLI 命令（通过 `java -jar oryxos-boot/target/oryxos-boot-1.0.0-SNAPSHOT.jar <cmd>` 或 `./tools/dev/oryxos <cmd>` 执行）：

```bash
oryxos init                          # 初始化工作区
oryxos status                        # 检查工作区配置与锁状态
oryxos profile create my-agent       # 创建 Agent 目录与模板
oryxos chat --profile my-agent       # 与指定 Agent 多轮对话
oryxos serve                         # 启动 REST API、调度与 /admin/ 管理台
oryxos tool list                     # 查看内置与 MCP 工具
```

完整 12 项子命令与运维说明见 [CLI 使用文档](docs/CliGuide.md)。

## 路线图

| 阶段 | 目标 | 主要内容 |
| --- | --- | --- |
| **阶段一：单机内核（当前建设方向）** | 在一个实例中运行和管理多个 Agent | 五大核心能力、Agent 目录、CLI/REST、MCP、记忆、基础沙箱、审计写入与定时任务 |
| **阶段二：底座分布式（规划）** | 提升容量与可用性 | 状态外置、多副本部署、调度协调、故障恢复与水平扩展 |
| **阶段三：跨节点协作（愿景）** | 让不同节点的 Agent 协同工作 | Agent 通信底座、A2A 接入、发现、任务委托与可靠异步协作 |

多租户、SSO、工具策略、完整审计查询、可观测性和 Web 管理能力将随各阶段逐步补齐。实现顺序以完整场景和实际需求为依据。

## 安全与部署边界

首阶段设计使用应用层文件、命令和 HTTP 白名单，配合执行超时及审计。它不提供容器或虚拟机级隔离；被允许的脚本可以自行访问网络，因此运行带脚本的 Agent 需要信任其来源。

首阶段 REST 以受控内网为使用前提，认证、多租户和更强隔离列入后续建设。密钥不应写入 Agent 指令或提交到仓库。

私有部署允许使用方掌控数据位置与访问范围；若配置外部模型 API、MCP Server 或通知渠道，相关请求仍会发送到指定服务。需要数据完全留在内网时，应选择相应的本地或私有服务。

## 文档

| 文档 | 内容 |
| --- | --- |
| [项目介绍](docs/oryxos.md) | 产品定位、愿景和设计原则 |
| [需求文档](docs/DemandAnalysis.md) | 功能范围、非功能目标和验收要求 |
| [技术方案](docs/TechnicalSolution.md) | 架构、模块、数据存储和关键流程 |
| [CLI 使用文档](docs/CliGuide.md) | 命令设计、工作区和配置说明 |
| [AI 编程指南](docs/AiProgrammingGuide.md) | Spec-Kit 开发流程与 user story 拆解 |
| [开发指南](CLAUDE.md) | 仓库约定、实现约束和已识别的文档差异 |
| [行业调研](docs/IndustryResearch.md) | 项目背景及生态分析 |
| [oryx-labs 社区](docs/oryx-labs.md) | 社区理念与参与方式 |

## 参与贡献

OryxOS 由 **oryx-labs** 发起，以 AI coding 推进工程建设。欢迎参与设计讨论、澄清需求、完善文档、实现模块、补充测试或提供真实使用场景。

提交贡献时建议：

1. 通过 Issue 描述问题或提案，较大的架构变更先讨论范围与接口。
2. 阅读相关设计和 [开发指南](CLAUDE.md)，使改动符合当前阶段目标。
3. 提交聚焦单一问题的 Pull Request，说明改动原因、验证方式和结果；涉及行为或配置变更时同步文档。

主体开发计划按 Provider → ReAct → Memory / Tool → Web Service 的依赖顺序推进。小范围修复与文档改进可直接参与。

## 许可证

项目计划采用 **Apache License 2.0**。当前仓库尚未添加 `LICENSE` 文件，正式许可文本将在发布前补齐。
