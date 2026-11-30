# Phase 0 Research: Memory 边界核查与依赖确认（第 21/22 节）

**Date**: 2026-11-30
**Branch**: `011-lesson22-memory-boundary`

## 1. 离线依赖树核查（H3 写前核实）

执行命令：
```bash
ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home \
  ./tools/dev/mvnw -B -o -pl oryxos-memory dependency:tree
```

结果（`BUILD SUCCESS`）：
- `io.github.oryx-labs:oryxos-core:jar:1.0.0-SNAPSHOT:compile`
- `com.fasterxml.jackson.core:jackson-databind:jar:2.21.4:compile`
- `org.apache.httpcomponents.client5:httpclient5:jar:5.6.5:compile`（传递 `slf4j-api:2.0.18`）
- `io.github.oryx-labs:oryxos-storage:jar:1.0.0-SNAPSHOT:test`
- `org.junit.jupiter:junit-jupiter:jar:5.12.2:test`（含 `junit-jupiter-api`、`junit-jupiter-params`、`junit-jupiter-engine`）

**结论**：`oryxos-memory` 零外部向量库依赖、零新增依赖需求；JUnit 5 与 `@TempDir`、`@DisplayName`、`@Tag` 均已在锁定依赖中。

## 2. 生产代码逐项核查结论

| 核查项 | 对应生产类与行号 | 实测结论 |
| --- | --- | --- |
| 统一门面 `MemoryService` 实现 `MemoryPort` | `oryxos-memory/.../MemoryService.java:11-50`、`oryxos-core/.../memory/MemoryPort.java:5-8` | `load(ExecutionContext)` 调用 `history.history(...)` 恰好一次，调用 `store.loadAll(ctx)` 一次；分离 `CORE` 与 `ARCHIVAL`，`CORE` 原样拼接不截断，`ARCHIVAL` 按 `createdAt DESC, id DESC` 排序后以 `MemoryTextCodec.bounded(archival, archivalLimit)`（默认 ≤ 4000 码点）截断；加载过程不写任何新记忆；凭据包含检查拦在返回前 |
| `PromptBuilder` 集成点 | `oryxos-core/.../react/ReActLoop.java:51-52`、`oryxos-core/.../context/PromptBuilder.java:17-42` | `ReActLoop` 每轮调用 `prompts.build(ctx, memory.load(ctx), registry.available(ctx.agent()), roundNumber)`；`PromptBuilder` 将 `CORE memory` 与有界 `ARCHIVAL memory` 拼入 system prompt，将 `memory.recent()` + `memory.current()` 拼入 `orderedMessages`（会话历史只注入一次） |
| 坑一：无缓存写后立读 | `oryxos-memory/.../backend/MarkdownMemoryStore.java:62-81,162-173`、`SqliteMemoryStore.java:30-67` | `MarkdownMemoryStore.read()` 每次均经 `Files.readString(path, UTF_8)` 直接读盘无内存缓存；写入走临时文件 `FileChannel.force(true)` + `ATOMIC_MOVE` + 目录 `force(true)`；写入后下一次 `load`/`recall` 立即可见 |
| 坑二：截断只裁归档区、核心区一字不动 | `MemoryService.java:28-49`、`MemoryTextCodec.java:33-36` | `core` 不经过 `bounded(...)`，无论多长 100% 原样返回；`archival` 按时间倒序保留最新并按 Unicode 码点截断至 `archivalLimit`（默认 4000）；底层存储保留全部归档条目供 `recall` 检索 |
| 坑三：`save_memory` 显式 `scope`、缺省 `ARCHIVAL` | `oryxos-memory/.../tool/SaveMemoryTool.java:20-57` | Schema 声明 `scope` 为可选枚举 `["CORE","ARCHIVAL"]`；`execute` 中 `args.getOrDefault("scope", "ARCHIVAL")` 缺省写 `ARCHIVAL`；`authorize` 先校验工作区锁/路径并在落盘前拦截 `ctx.redactor().containsSecret(text)` |
| 坑四：`recall_memory` 简单关键词包含、只搜归档、未命中不抛异常 | `oryxos-memory/.../tool/RecallMemoryTool.java:21-45`、`MarkdownMemoryStore.java:76-81`、`SqliteMemoryStore.java:62-67` | `recall` 仅扫描 `MemoryEntry.Scope.ARCHIVAL`（不搜 `CORE`），用 `MemoryTextCodec.keyword(...).contains(key)` 做 NFC+CaseFolding 字面包含匹配；未命中时 `RecallMemoryTool.execute` 返回 `ToolResult.success("No matching archival memory")` 而不抛异常 |
| 红线：`USER.md` 全程只读 | 全仓 `grep -rn "USER\.md" oryxos-*/src/main/` | 仅 `InitCommand` 首次幂等初始化模板与 `AGENT.md` 默认 `bootstrap` 引用；`ContextLoader` 只读；`oryxos-memory` 仅读写 `.oryxos/memory/MEMORY.md`，无任何写 `USER.md` 路径 |
| 三档后端可插拔切换 | `oryxos-memory/.../MemoryBackendFactory.java:11-34`、`oryxos-boot/.../MemoryConfiguration.java:29-61` | 按 `runtime.yaml` 中 `memory.backend`（`md`/`sqlite`/`mem0`）构造 `LongTermMemoryStore`，上层 `MemoryService`/`PromptBuilder`/`ReActLoop`/`SaveMemoryTool`/`RecallMemoryTool` 零改动 |

## 3. 设计决策记录

### Decision 1: 零改动生产代码，聚焦补齐 3 个课件验收 harness 与文档对账
- **Decision**: 保持 `oryxos-core` / `oryxos-memory` / `oryxos-storage` / `oryxos-boot` 既有生产代码零改动；在 `oryxos-memory` 新增 `LongTermMemoryTest`、`MemoryToolsTest`、`MemoryServiceTest`，同步 `us3-memory` 测试分组并交付 `lesson-22-revision.md`。
- **Rationale**: 逐行核查确认生产代码已完整且更严谨地满足第 21/22 节全部核心契约与技术方案 §5；修改既有类名或签名（如把 `LongTermMemoryStore` 改成单类 `LongTermMemory`、把 `MemoryPort` 改回 `MemoryService` 接口、把 `MEMORY.md` 降级为无校验和格式）会破坏宪章 v1.0.0 与 spec 001~010 既定契约，违反软门禁条款 2/4。
- **Alternatives considered**: 新增包装壳类强行凑 `LongTermMemory` / `MemoryScope` 命名——违反 `oryxos-lesson-dev` H5（不建文档外冗余抽象层）与宪章 VII，已否决。

### Decision 2: 500 条归档灌入测试的时钟确定性与性能考量
- **Decision**: 在 `LongTermMemoryTest` 落地课件回归测试 `truncationOnlyTrimsArchival_preservesCoreMemoryIntact`（`@DisplayName("截断只裁归档区_核心记忆一字不能少")`）时，真实向 `MarkdownMemoryStore` 写入 1 条 `CORE` 记忆 + 500 条 `ARCHIVAL` 流水（`"归档流水 0"` ~ `"归档流水 499"`，总长约 4400 字 > 4000 上限），使用单调递增的 `TimeSource` 构造 `ExecutionContext`，再经 `MemoryService(..., 4000).load(ctx)` 验证核心记忆完整、`"归档流水 0"` 被裁、`"归档流水 499"` 保留。
- **Rationale**: 真实 `MarkdownMemoryStore` 每次写入执行原子替换 + `fsync`，在单调递增时钟下保证 `createdAt` 严格递增（消除极快磁盘同微秒写入的 UUID 破平不确定性），且严格保真课件循环 500 次与全部 3 条断言，不放宽任何阈值。
- **Alternatives considered**: 减少循环次数或调小 4000 阈值——违反反作弊规则（不得放宽阈值），已否决。

## 4. 基线快照

- `us3-memory` 当前分组：20 项必需用例（`SessionContractTest` 5 + `Mem0ProtocolContractTest` 6 + `MemoryContractTest` 6 + `MemoryFacadeIntegrationTest` 3），运行 `./tools/dev/mvnw -B -o test -Dgroups=us3-memory` 实测 PASS（9.75s）。
- 质量基线（`config/quality/baseline.json`）：444 条。
