# Final Verification Evidence: 第 22 节 Memory 三层记忆边界对齐（011-memory-boundary-refactor）

**Date**: 2026-11-30
**Branch**: `011-lesson22-memory-boundary`（基于 `origin/main` `95421cb`）
**JDK**: `/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home`（OpenJDK 21.0.13）

---

## 1. 全量门禁构建（DoD 证据 1 & 4）

### 1.1 `us3-memory` 分组门禁

```bash
ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home \
  ./tools/dev/mvnw -B -o test -Dgroups=us3-memory
```

- 结果：`BUILD SUCCESS`（16.435 s）
- 门禁输出：`Test evidence PASS: 28 required cases; run 4c77d0bb-9c68-4d46-ab28-14badc728ead`

### 1.2 全量 `clean verify`（含 Spotless / Checkstyle / P3C / PMD / SpotBugs / FindSecBugs / 全部前序第 16~20 节回归）

```bash
ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home \
  ./tools/dev/mvnw -B -o clean verify
```

- 结果：`BUILD SUCCESS`（10:52 min），10/10 Reactor 模块全部通过：
  - `oryxos` / `oryxos-core` / `oryxos-provider` / `oryxos-storage` / `oryxos-memory` / `oryxos-tool` / `oryxos-channel-cli` / `oryxos-web` / `oryxos-cli` / `oryxos-boot` 全部 `SUCCESS`
- 测试报告门禁：`Test evidence PASS: 405 required cases; run 825030f5-da73-4e55-9743-902cc17f89fb`（含前序第 16~20 节及全部本地回归组，0 失败 / 0 错误 / 0 跳过）
- 静态与安全门禁：`Quality gate PASS: 444 baseline entries, 4011 report-only findings`

### 1.3 质量基线不增长检查

```bash
./tools/dev/quality-baseline --check-shrink origin/main
```

- 输出：`Baseline did not grow against origin/main: 444 entries`

### 1.4 腾讯云托管 Agent 记忆工具配置补齐复验

- 同步为 `deploy/tencent-cloud/config/agents/{kimi-assistant,weather,feishu-notify}/AGENT.md` 补齐 `save_memory` / `recall_memory` 与记忆使用安全约束，并更新 `TencentCloudConfigTemplateTest`。
- 复跑 `./tools/dev/mvnw -B -o verify` → **`BUILD SUCCESS`**（10/10 模块通过，耗时 10:34 min）：
  - `TencentCloudConfigTemplateTest`：4/4 PASS（0.026 s）
  - `Test evidence PASS: 405 required cases; run c94d5b78-5b2b-462d-b5eb-6c471fddf343`
  - `Quality gate PASS: 444 baseline entries, 4011 report-only findings`
  - `./tools/dev/quality-baseline --check-shrink origin/main`：`Baseline did not grow against origin/main: 444 entries`

---

## 2. 课件验收 Harness 映射核对（DoD 证据 2）

| 课件测试类 | 存在且非空 | 用例数 | 关键回归测试逐项对号 |
| --- | --- | --- | --- |
| `LongTermMemoryTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/LongTermMemoryTest.java`（7,437 bytes） | 3/3 PASS | ✅ `truncationOnlyTrimsArchival_preservesCoreMemoryIntact`（`@DisplayName("截断只裁归档区_核心记忆一字不能少")`，500 条归档流水灌入 > 4000 字）<br>✅ `writtenEntryIsImmediatelyReadable_noCachingAllowed`（`@DisplayName("写入后立刻可读_不允许有缓存")`）<br>✅ `scopeRoutesToCorrectSection_andRecallSearchesArchivalOnly`（分区路由、只搜归档、重开持久） |
| `MemoryToolsTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/tool/MemoryToolsTest.java`（6,130 bytes） | 3/3 PASS | ✅ `saveMemory_defaultsToArchivalWhenScopeOmitted`（缺省 `scope` 写归档）<br>✅ `saveMemory_routesExplicitCoreAndArchivalScopes_withoutModifyingUserMd`（显式路由 + 凭据拦截 + `USER.md` 只读）<br>✅ `recallMemory_returnsFriendlyMessageOnMissWithoutThrowing`（未命中返回友好提示不抛异常） |
| `MemoryServiceTest` | `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/MemoryServiceTest.java`（10,246 bytes） | 2/2 PASS | ✅ `buildContext_combinesCoreAndSessionHistoryWithoutUnboundedArchival`（核心记忆 + 单次会话历史 + 有界归档不整体注入 + `PromptBuilder` 集成）<br>✅ `buildContext_isolatesPromptFromBackendChoiceAndBlocksSecrets`（后端隔离 + 凭据拦截） |

---

## 3. 本节交付物存在性核对（DoD 证据 3）

- 代码：
  - `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/memory/MemoryPort.java`（存在）
  - `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/memory/LongTermMemoryStore.java`（存在）
  - `oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/memory/MemoryEntry.java`（含 `Scope` 枚举，存在）
  - `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/MemoryService.java`（存在）
  - `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/backend/{Markdown,Sqlite,Mem0}MemoryStore.java`（均存在）
  - `oryxos-memory/src/main/java/io/github/oryxlabs/oryxos/memory/tool/{Save,Recall}MemoryTool.java`（均存在）
- 测试：`LongTermMemoryTest.java`、`MemoryToolsTest.java`、`MemoryServiceTest.java`（均存在且通过）
- 文件约定：`.oryxos/memory/MEMORY.md`（由 `MarkdownMemoryStore` + `MemoryTextCodec` 读写并在 `LongTermMemoryTest` 实测验证）
- 集成点：`oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/context/PromptBuilder.java` + `ReActLoop.java`（在 `MemoryServiceTest` 与 `MemoryFacadeIntegrationTest` 实测验证）
- 文档：`specs/011-memory-boundary-refactor/lesson-22-revision.md`（存在）

---

## 4. H4 六条全局不变量与红线自查（DoD 证据 5）

1. **涉外 IO 前置校验**：`MarkdownMemoryStore` 每次读写前校验工作区锁与真实路径/防符号链接越界；`SaveMemoryTool` 写入前 `authorize` 拦截已登记凭据；`Mem0Client` 仅连接配置端点。统一 `Sandbox.enforce` 留待第 24 节收敛。
2. **审计落表**：`save_memory`/`recall_memory` 走统一 `ToolExecutor` → `tool_invocations` 审计链（在 `MemoryFacadeIntegrationTest` 实测覆盖），LLM 调用走 `llm_calls`。
3. **无明文密钥**：`grep` 核查 `oryxos-memory/src/main/` 零明文 key；`Mem0` 凭证经 `SecretResolver` 解析 `${ENV_VAR}`。
4. **`session_id` 唯一构造**：`oryxos-memory` 不拼接 `session_id`，全部委托 `SessionHistoryPort` / `SessionManager`。
5. **无 Reactor / `CompletableFuture` / 新增业务线程池**：本节新增测试与 `oryxos-memory` 主代码零引入 Reactor / `CompletableFuture` / 业务线程池（`Mem0Client` 原有单线程 HTTP 超时取消器属 spec 001 既有代码，本次未改动）。
6. **无 Spring AI 自动工具执行路径**：`oryxos-memory/src/main/` 零引用 `ChatClient` / `ToolCallingManager` / `internalToolExecutionEnabled`。
7. **额外红线与依赖方向**：
   - `grep -rn "USER\.md" oryxos-*/src/main/` 仅见 `InitCommand` 初始模板与 `AGENT.md` 默认 `bootstrap` 引用，零运行期写入路径。
   - `grep -rn "oryxos\.storage\|oryxos\.boot\|oryxos\.tool" oryxos-memory/src/main/` 为 0 匹配（无反向依赖）。

---

## 5. 剩余人工验收项（DoD 证据 6）

1. **真实模型端到端体感**：配置真实模型（DeepSeek / Kimi）运行 `oryxos chat`，在对话中表达长期偏好确认 Agent 主动调用 `save_memory`，再开新会话验证核心记忆“始终在场”。
2. **跨进程重启目检**：重启进程后目检工作区 `.oryxos/memory/MEMORY.md` 内容完整保留。
3. **人工复核 `USER.md` 与 `MEMORY.md` 分工**：确认 `USER.md` 全程只读、仅 `MEMORY.md` 由 `save_memory` 写入。
4. **自托管 Mem0 真实验收（可选）**：仅在切换 `memory.backend: mem0` 时按 `tools/mem0/README.md` 运行 `-Doryxos.tests.mode=real -Dgroups=real-mem0`。
