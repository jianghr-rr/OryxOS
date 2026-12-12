# 第 30 节课件修订建议（对照现行单目录架构与生产代码）

本文记录 `docs/第30节：Web Service 动态管理 Agent.md` 与现行生产架构（宪章 v1.0.0、TechnicalSolution §11 及第 29 节已落地的单目录模型）的对照关系与建议修订点，供后续课件同步使用。

## 1. 保留并已确认的架构对照

| 维度 | 课件现行表述 | 现行生产实现 | 依据 |
| --- | --- | --- | --- |
| 存储与归档模型 | `skillStore`（`.oryxos/skills/<name>.md`）+ `profileStore`（`.oryxos/profiles/<name>.yaml`）双文件分别写入/归档 | **单目录自足模型**：`AgentStore` / `WorkspaceAgentStore` 读写 `.oryxos/agents/<name>/AGENT.md`，删除时将整个目录移至 `.oryxos/archive/<name>-<timestamp>/`（不物理删） | TechnicalSolution §11.1~11.3 & 第 29/30 节软门禁确认 |
| 核心编排类 | `AgentLifecycleService`（带 `@Service`） | `oryxos-core/.../core/agent/AgentLifecycleService`（**零 Spring 依赖**，由 `oryxos-boot` 的 `WebApiConfiguration` 装配） | 宪章原则 III（核心模块零框架依赖） |
| 目录与调度类 | `ProfileRegistry`、`AgentScheduler.unregisterProfile` | 复用现行 `AgentCatalog`（新增 `exists`/`find`/`remove`）与 `ScheduleCoordinator`（新增 `unregisterProfile`） | 保持与第 25/29 节生产类连续性 |
| Controller 与错误信封 | `AgentApiController`、统一 `ErrorBody` | 扩展既有 `AgentController`（`POST/GET/GET{name}/PUT{name}/DELETE{name} /api/v1/agents`，保留 `/invoke`），统一走 `ApiResponse<T>` 与 `ApiExceptionHandler`（`AGENT_ALREADY_EXISTS` → 400，`NOT_FOUND` → 404） | 复用第 24/26 节既有 Web 契约 |
| 管理台前端 | 提示词追加“Agent 管理”页 | 在现有原生静态控制台 `oryxos-web/src/main/resources/static/admin/`（零构建、严格 CSP）的 Agent 视图直接补齐列表、新建表单、查看/编辑与二次确认删除 | 与第 26 节管理台技术选型一致 |

## 2. 验收 Harness 测试映射

| 课件点名测试类 | 实际落地路径 | 覆盖关键守点 |
| --- | --- | --- |
| `AgentLifecycleServiceTest` | `oryxos-core/src/test/java/io/github/oryxlabs/oryxos/core/agent/AgentLifecycleServiceTest.java` | create 四步 `InOrder` 顺序；name 冲突第①步拒绝且零文件写入；第③步注册失败回滚已写文件且不调定时；delete 严守“注销定时 → 移出索引 → 归档”顺序；update 改 schedules 先 unregister 后 register；真实目录归档 |
| `AgentApiControllerTest` | `oryxos-web/src/test/java/io/github/oryxlabs/oryxos/web/AgentApiControllerTest.java` | `@WebMvcTest` 覆盖 5 个 CRUD 端点薄转发、兼容课件 snake_case 请求体、冲突 400、不存在 404 及统一 `ApiResponse` 信封 |

## 3. 建议课件微调点

1. 第三节 `AgentLifecycleService` 代码片段建议去掉双文件 `skillStore`/`profileStore` 拆分，统一为单目录 `agentStore.write` / `agentStore.delete` / `agentStore.archive`，与第 29 节和 TechnicalSolution §11 保持一致。
2. 第四节 `AgentApiControllerTest` 描述中建议把 `ErrorBody` 同步为第 24/26 节实际使用的统一信封 `ApiResponse`。
