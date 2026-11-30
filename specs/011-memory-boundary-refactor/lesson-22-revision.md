# 第 22 节课件修订建议（Memory 三层记忆边界对齐）

**对应规格**：`specs/011-memory-boundary-refactor/spec.md`
**对齐基线**：宪章 v1.0.0、spec 001~010、`docs/TechnicalSolution.md` §5 / §10

---

## 1. 保留偏差与代码对照表

| 编号 | 课件原写法 | 现行生产实现 | 代码位置 | 保留依据 |
| --- | --- | --- | --- | --- |
| D1 | 长期记忆仅做单个文件类 `LongTermMemory`，直接提供 `append` / `load` / `recallByKeyword` / `truncateIfNeeded` | 按技术方案 §5 抽离可插拔 `LongTermMemoryStore` 接口（`oryxos-core`），核心阶段一次性交付三档实现：`MarkdownMemoryStore`（默认，`md`）、`SqliteMemoryStore`（`sqlite`）、`Mem0MemoryStore`（自托管 `mem0`），由 `MemoryBackendFactory` 按 `runtime.yaml` 的 `memory.backend` 选型 | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/memory/LongTermMemoryStore.java`、`oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/MemoryBackendFactory.java`、`oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/backend/{Markdown,Sqlite,Mem0}MemoryStore.java` | 技术方案 §5 与宪章 III/spec 001 已确认三档后端为单机核心范围；默认 `md` 零外部依赖，切换后端上层零改动 |
| D2 | `MemoryService` 接口同时暴露 `buildContext(Session)`、`remember(String, MemoryScope)`、`recall(String)`，`MemoryTools` 调用 `MemoryService` | 上下文门面契约 `MemoryPort.load(ExecutionContext)` 位于 `oryxos-core`，由 `oryxos-memory` 的 `MemoryService` 实现（组合 `SessionHistoryPort` + `LongTermMemoryStore`）；显式记忆工具 `SaveMemoryTool`/`RecallMemoryTool` 直接依赖 `oryxos-core` 的 `LongTermMemoryStore` 契约 | `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/memory/MemoryPort.java`、`oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/MemoryService.java`、`oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/tool/{Save,Recall}MemoryTool.java` | 依赖倒置隔离引擎与存储实现，遵循不修改前序公共接口原则（宪章 III / 软门禁条款 4） |
| D3 | `MEMORY.md` 采用中文分区标题 `## 核心记忆` / `## 归档记忆` 与 `- [yyyy-MM-dd] 内容` 行格式 | `MarkdownMemoryStore` + `MemoryTextCodec` 采用 `# OryxOS Memory v1` 头、`## CORE` / `## ARCHIVAL` 分区及带长度定界和 SHA-256 校验和的 `<!-- oryx-entry ... -->` 记录块；写入经临时文件 `FileChannel.force(true)` + `ATOMIC_MOVE` + 目录刷盘；文件损坏抛出 `MEMORY_CORRUPT` 并保留现场不静默清空 | `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/backend/MarkdownMemoryStore.java`、`MemoryTextCodec.java` | 防止用户内容注入伪造记录边界、防崩溃半写损坏与静默数据丢失（宪章 IV / V） |
| D4 | `LongTermMemory.load()` 内部直接截断归档区并返回拼接字符串 | `LongTermMemoryStore.load`/`loadAll` 返回底层完整原文 `List<MemoryEntry>`（保障 `recall_memory` 能检索全部历史归档）；由 `MemoryService.load(ExecutionContext)` 在组装 `ContextMemory` 时保持 `CORE` 100% 完整，仅对 `ARCHIVAL` 按时间倒序保留最新并按 Unicode 码点截断至 `archival_context_characters`（默认 ≤ 4000），同时执行凭据防泄露检查 | `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/MemoryService.java`、`oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/backend/MemoryTextCodec.java`、`oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/context/PromptBuilder.java` | 区分“存储层完整持久化”与“提示词层有界上下文注入”，避免多字节 Emoji 被截断成乱码，职责边界更清晰 |
| D5 | `MemoryTools` 为单一带 Spring AI `@Tool` 注解类，`save_memory` 接受小写 `core`/`archival` 返回 `"已记住"`，`recall_memory` 参数名 `keyword` 且未命中返回 `"没有找到相关记忆"` | 拆分为两个独立内置 `OryxTool` 实现类 `SaveMemoryTool`（`save_memory`）与 `RecallMemoryTool`（`recall_memory`），由 `MemoryToolConfiguration` 注册进统一 `ToolRegistry` 走 `ToolExecutor`；`save_memory` 离线 Schema 声明可选 `scope` 枚举 `["CORE","ARCHIVAL"]`（缺省 `ARCHIVAL`），写入前拦截已登记凭据并返回结构化 `WriteReceipt` 文本；`recall_memory` 参数名 `query`，仅搜 `ARCHIVAL`，未命中返回 `Outcome.SUCCESS` + `"No matching archival memory"` 不抛异常 | `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/tool/SaveMemoryTool.java`、`RecallMemoryTool.java`、`oryxos-boot/src/main/java/io/github/oryxlabs/oryxos/boot/config/MemoryToolConfiguration.java` | 宪章 II 禁止 Spring AI 自动工具执行；独立 `OryxTool` 具备严格离线 Schema、前置 `authorize` 凭据拦截与精确副作用状态 |
| D6 | 课件未显式限定多 Agent / 多用户的长期记忆隔离策略 | 按宪章 v1.0.0 当前阶段约束：长期记忆在同一工作区内共享（不按 Agent 或用户隔离）；不同会话按 `channel + user + agent` 严格隔离对话历史 | `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/backend/MarkdownMemoryStore.java`、`oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/session/SessionManager.java` | 与已确认宪章 v1.0.0 表格“长期记忆 / 会话身份”口径一致 |
| D7 | 课件验收测试示例使用中文方法名（`截断只裁归档区_核心记忆一字不能少`、`写入后立刻可读_不允许有缓存`） | 按工程门禁统一使用语义等价的英文方法名，并在 `@DisplayName` 中逐字保留课件中文原文 | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/LongTermMemoryTest.java`、`MemoryServiceTest.java`、`tool/MemoryToolsTest.java` | 遵守 `oryxos-lesson-dev` H1/H5 与 P3C/Checkstyle 标识符规范 |

---

## 2. 验收 Harness 映射表

全部纳入 `tools/dev/test-groups.json` 的 `us3-memory` 分组（20 → 28 项）：

| 课件测试类 | 仓库路径 | 用例数 | 覆盖回归点 |
| --- | --- | --- | --- |
| `LongTermMemoryTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/LongTermMemoryTest.java` | 3 | **课件最值钱回归 1**（`截断只裁归档区_核心记忆一字不能少`：500 条归档灌入超 4000 字时核心区完整、最早归档被裁、最新归档保留、底层文件不丢条目）；**课件最值钱回归 2**（`写入后立刻可读_不允许有缓存`：写后同进程下一次 `load`/`recall` 立即可见）；`scope` 分区路由、磁盘 `## CORE`/`## ARCHIVAL` 验证、`recall` 只搜归档区及重开持久化 |
| `MemoryToolsTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/tool/MemoryToolsTest.java` | 3 | `save_memory` 缺省 `scope` 写入归档区；显式 `CORE`/`ARCHIVAL` 路由 + 凭据写盘前拦截 + `USER.md` 全程只读验证；`recall_memory` 空库/未命中返回 `"No matching archival memory"` 不抛异常及命中返回原文 |
| `MemoryServiceTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/MemoryServiceTest.java` | 2 | `MemoryService.load` + `PromptBuilder.build` 组合完整核心记忆、单次会话历史（读取计数严格为 1）与有界归档记忆（归档区不整体注入、加载不自动写入记忆）；门面切换不同后端实现无感及凭据进上下文拦截 |
| 既有 `MemoryContractTest` / `Mem0ProtocolContractTest` / `SessionContractTest` / `MemoryFacadeIntegrationTest`（及 `MarkdownReadConcurrencyTest`） | `oryxos-memory` / `oryxos-core` / `oryxos-boot` | 20（+ 并发读 1，零改动） | 保持多后端（`md`/`sqlite`/`mem0`）协议确认、并发写入、损坏保护、Unicode 折叠匹配、符号链接防逃逸与跨 Agent 共享/会话隔离全部回归全绿 |

---

## 3. 剩余人工验收项（自动化 harness 覆盖之外）

1. **真实模型全链路体感**：配置真实模型（DeepSeek / Kimi）运行 `oryxos chat`，在对话中表达长期偏好，确认 Agent 主动调用 `save_memory`；开启新会话，确认系统提示词自动携带核心记忆（“始终在场”体感）。
2. **跨进程重启目检**：重启进程后目检工作区 `.oryxos/memory/MEMORY.md` 内容完整保留。
3. **`USER.md` 只读与 `MEMORY.md` 可写复核**：结合代码审查复核全仓除 `InitCommand` 初始模板外无写入 `USER.md` 的代码路径。
4. **自托管 Mem0 真实验收（按需）**：若切换 `memory.backend: mem0`，按 `tools/mem0/README.md` 运行 `-Doryxos.tests.mode=real -Dgroups=real-mem0`。
