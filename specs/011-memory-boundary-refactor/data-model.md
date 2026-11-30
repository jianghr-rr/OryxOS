# Data Model & Test Mapping: Memory 三层记忆边界对齐（第 22 节）

## 1. 核心契约与数据模型（零变更，只读核对）

### 1.1 `MemoryPort` & `MemoryService`（统一门面）
- 接口：`io.github.oryxlabs.oryxos.core.memory.MemoryPort`（`oryxos-core`）
  - `ContextMemory load(ExecutionContext context)`
- 实现：`io.github.oryxlabs.oryxos.memory.MemoryService`（`oryxos-memory`）
  - 构造：`MemoryService(SessionHistoryPort history, LongTermMemoryStore store, int archivalLimit)`（`archivalLimit` 须 > 0，上限 4000 码点）
  - 行为约束：
    1. 调 `history.history(sessionId, turnId, maxHistoryTurns)` 恰好 1 次；
    2. 调 `store.loadAll(ctx)` 实时读取（无缓存）；
    3. `CORE` 条目原文完整拼接，永不截断；
    4. `ARCHIVAL` 条目按 `(createdAt DESC, id DESC)` 排序拼接，经 `MemoryTextCodec.bounded(archival, archivalLimit)` 按 Unicode 码点截断保留最新；
    5. 若 `core` 或 `archival` 含 `ctx.redactor()` 已登记凭据，抛 `OryxError("MEMORY_UNAVAILABLE", ...)`；
    6. 不触发任何写操作（永不自动提炼对话）。

### 1.2 `LongTermMemoryStore` & 三档后端实现
- 接口：`io.github.oryxlabs.oryxos.core.memory.LongTermMemoryStore`（`oryxos-core`）
  - `String backend()`、`UUID workspaceId()`
  - `void authorize(ExecutionContext context)`
  - `List<MemoryEntry> load(MemoryEntry.Scope scope, ExecutionContext context)`
  - `List<MemoryEntry> loadAll(ExecutionContext context)`
  - `WriteReceipt save(String content, MemoryEntry.Scope scope, ExecutionContext context)`
  - `List<MemoryEntry> recall(String query, ExecutionContext context)`
- 实现（均在 `oryxos-memory`）：
  - `MarkdownMemoryStore`（默认，`backend = "md"`）：读写 `.oryxos/memory/MEMORY.md`，`## CORE` / `## ARCHIVAL` 分区，长度定界 + SHA-256 校验和，临时文件刷盘 + `ATOMIC_MOVE` + 目录刷盘，每次读盘无缓存，损坏不回退为空。
  - `SqliteMemoryStore`（`backend = "sqlite"`）：委托 `MemoryRecordStore`（`oryxos-storage` `JpaMemoryRecordStore`）落 `memory_entries` 表。
  - `Mem0MemoryStore`（`backend = "mem0"`）：本地 `memory_entries` 账本 + 自托管 Mem0 REST 投影确认。

### 1.3 `MemoryEntry` / `ContextMemory` / `WriteReceipt`
- `MemoryEntry.Scope`：`CORE`、`ARCHIVAL`
- `ContextMemory`：`record ContextMemory(List<ChatMessage> recent, List<ChatMessage> current, String core, String archival)`
- `WriteReceipt`：记录 `sourceEntryId`、`sourceStored`、`projectionState`、`writeStatus`、`safeMessage`

### 1.4 显式记忆工具（`SaveMemoryTool` / `RecallMemoryTool`）
- `SaveMemoryTool`（`save_memory`）：
  - Schema：`content`（必填非空白字符串）、`scope`（可选枚举 `["CORE","ARCHIVAL"]`，缺省 `"ARCHIVAL"`）、`additionalProperties: false`
  - `authorize`：校验 store 就绪、工作区合法、拒绝 `ctx.redactor().containsSecret(content)`
  - `execute`：落盘并返回包含 `sourceEntryId` 与状态的 `ToolResult`
- `RecallMemoryTool`（`recall_memory`）：
  - Schema：`query`（必填非空白字符串）、`additionalProperties: false`
  - `authorize`：校验 store 就绪与工作区合法
  - `execute`：仅查 `ARCHIVAL`；未命中返回 `ToolResult.success("No matching archival memory")`（不抛异常）；命中返回逐行 `id: rawContent`

---

## 2. 课件验收 Harness 3 类映射设计（均打 `@Tag("us3-memory")`）

| 测试类 | 路径 | 英文测试方法名 | `@DisplayName`（保留课件原文语义） | 覆盖的验收点 / 回归守点 |
| --- | --- | --- | --- | --- |
| `LongTermMemoryTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/LongTermMemoryTest.java` | `truncationOnlyTrimsArchival_preservesCoreMemoryIntact` | `截断只裁归档区_核心记忆一字不能少` | **课件最值钱回归 1**：写入 `"用户叫小王，偏好用 Java"` 至 `CORE`，连续写入 500 条 `"归档流水 0"`~`"归档流水 499"` 至 `ARCHIVAL`（总长 > 4000 字），经 `MemoryService(..., 4000).load(ctx)` 验证核心记忆完整保留、`"归档流水 0"` 被裁去、`"归档流水 499"` 被保留；同时验证底层 `MEMORY.md` 完整保留 500 条归档 |
| `LongTermMemoryTest` | 同上 | `writtenEntryIsImmediatelyReadable_noCachingAllowed` | `写入后立刻可读_不允许有缓存` | **课件最值钱回归 2**：写入 `"刚记的事"` 至 `ARCHIVAL`，同一进程下一次 `load` 与 `recall("刚记的事")` 立即可见/立即命中；再追加新条目到 `CORE` 与 `ARCHIVAL`，继续立即可见无缓存延迟 |
| `LongTermMemoryTest` | 同上 | `scopeRoutesToCorrectSection_andRecallSearchesArchivalOnly` | `scope 路由到正确区块且 recall 只搜归档区` | 分别写入 `CORE` 与 `ARCHIVAL`，验证 `load(CORE)` / `load(ARCHIVAL)` 严格隔离、磁盘 `MEMORY.md` 含 `## CORE` 与 `## ARCHIVAL` 分区、`recall` 只命中归档区关键词而不命中核心区关键词，且重新创建 `MarkdownMemoryStore` 实例后内容持久保留 |
| `MemoryToolsTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/tool/MemoryToolsTest.java` | `saveMemory_defaultsToArchivalWhenScopeOmitted` | `save_memory 缺省 scope 写入归档区` | 调用 `SaveMemoryTool` 仅传 `content` 省略 `scope`，验证返回 `SUCCESS`、条目写入 `ARCHIVAL` 而非 `CORE`、立即可被 `RecallMemoryTool` 检出 |
| `MemoryToolsTest` | 同上 | `saveMemory_routesExplicitCoreAndArchivalScopes_withoutModifyingUserMd` | `save_memory 显式路由核心与归档区且不改动只读 USER.md` | 分别以 `scope=CORE` 和 `scope=ARCHIVAL` 调用 `SaveMemoryTool`，验证各入对应分区、`CORE` 不被 `recall_memory` 检出，且工作区 `USER.md` 字节内容在全部写入前后完全一致 |
| `MemoryToolsTest` | 同上 | `recallMemory_returnsFriendlyMessageOnMissWithoutThrowing` | `recall_memory 关键词未命中返回友好提示不抛异常` | 归档区无匹配项时调用 `RecallMemoryTool`，验证不抛异常、返回 `Outcome.SUCCESS` 且内容为 `"No matching archival memory"`；命中时返回包含匹配内容的成功结果 |
| `MemoryServiceTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/MemoryServiceTest.java` | `buildContext_combinesCoreAndSessionHistoryWithoutUnboundedArchival` | `buildContext 返回核心记忆与会话历史组合且归档区不整体注入` | 准备核心记忆、超预算归档记忆与会话近期/当前消息，调用 `MemoryService.load(ctx)` 并传入 `PromptBuilder.build(...)`，验证：① `SessionHistoryPort` 恰好调用 1 次；② system prompt 包含完整核心记忆；③ 归档记忆被预算截断（不整体注入全量归档）；④ `orderedMessages` 包含完整会话历史；⑤ 加载上下文不会向存储写入任何新记忆 |
| `MemoryServiceTest` | 同上 | `buildContext_isolatesPromptFromBackendChoiceAndBlocksSecrets` | `MemoryService 门面隔离后端实现并拦截凭据进入上下文` | 验证同一 `MemoryService` 分别挂载 `MarkdownMemoryStore` 与内存 `LongTermMemoryStore` 替代实现时行为一致（门面墙解耦），且当记忆中出现已登记凭据时 `load(ctx)` 抛出 `OryxError("MEMORY_UNAVAILABLE")` 阻止进入上下文 |
