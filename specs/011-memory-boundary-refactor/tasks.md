# Tasks: Memory 三层记忆边界对齐与验收 harness（第 22 节）

**Input**: Design documents from `/specs/011-memory-boundary-refactor/`
**Prerequisites**: plan.md (required), spec.md (required), research.md, data-model.md, quickstart.md

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (US1, US2, US3, US4)
- All test method names MUST be in English with `@DisplayName` preserving the lesson's original Chinese phrasing.

---

## Phase 1: Setup & Baseline Snapshot (S0)

- [x] T001 记录 `oryxos-memory` 离线依赖树核查结果（`oryxos-core`、`jackson-databind:2.21.4`、`httpclient5:5.6.5`、`slf4j-api:2.0.18`、`oryxos-storage(test)`、`junit-jupiter:5.12.2`）、当前 `us3-memory` 分组基线（20 项）与质量基线现状（444 条），写入 `specs/011-memory-boundary-refactor/evidence/baseline-snapshot.md`

---

## Phase 2: User Story 1 - 长期记忆无缓存写后立读、归档专属截断与分区路由 (Priority: P1) 🎯 MVP

**Goal**: 落地课件两个最值钱回归测试与分区路由/只搜归档测试到 `LongTermMemoryTest`，钉死坑一（无缓存）、坑二（截断只裁归档区核心记忆一字不少）、坑三（scope 分区）、坑四（只搜归档区）及跨重开持久化。

**Independent Test**: `ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o -pl oryxos-memory test -Dtest=LongTermMemoryTest`

- [x] T002 [P] [US1] 在 `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/LongTermMemoryTest.java` 新增 3 项测试（`@Tag("us3-memory")`，使用 `@TempDir`）：
  1. `truncationOnlyTrimsArchival_preservesCoreMemoryIntact`（`@DisplayName("截断只裁归档区_核心记忆一字不能少")`）：写入 `"用户叫小王，偏好用 Java"` 至 `MemoryEntry.Scope.CORE`，循环 500 次写入 `"归档流水 " + i` 至 `MemoryEntry.Scope.ARCHIVAL`（总长 > 4000 字符，采用单调递增 `TimeSource` 保证时间戳严格有序），经 `MemoryService(..., 4000).load(ctx)` 断言核心区完整包含 `"用户叫小王，偏好用 Java"`、归档区不包含 `"归档流水 0"`、归档区包含 `"归档流水 499"`，且底层 `MarkdownMemoryStore.load(ARCHIVAL, ctx)` 仍完整保留 500 条原文；
  2. `writtenEntryIsImmediatelyReadable_noCachingAllowed`（`@DisplayName("写入后立刻可读_不允许有缓存")`）：向 `MarkdownMemoryStore` 写入 `"刚记的事"`（`ARCHIVAL`），立即断言同进程下一次 `load` 包含 `"刚记的事"` 且 `recall("刚记的事")` 非空命中，继续追加新条目到 `CORE` 与 `ARCHIVAL` 仍立即可见；
  3. `scopeRoutesToCorrectSection_andRecallSearchesArchivalOnly`（`@DisplayName("scope 路由到正确区块且 recall 只搜归档区")`）：分别写入 `CORE` 与 `ARCHIVAL`，断言磁盘 `.oryxos/memory/MEMORY.md` 含 `## CORE` / `## ARCHIVAL` 分区、两区互不串区、`recall` 命中归档关键词且对核心独有关键词返回空，重新实例化 `MarkdownMemoryStore` 后内容完整可读。
- [x] T003 [US1] 运行 `oryxos-memory` 定向测试验证 `LongTermMemoryTest` 3 项全部通过，确认 500 条真实落盘耗时合理且零抖动（红灯当场修）

---

## Phase 3: User Story 2 - 显式记忆工具的缺省分区、未命中容错与只读边界 (Priority: P1)

**Goal**: 落地课件命名测试类 `MemoryToolsTest`，钉死 `save_memory` 缺省写入归档、显式 `CORE`/`ARCHIVAL` 路由、`recall_memory` 未命中返回友好提示不抛异常、已登记凭据写盘拦截及 `USER.md` 全程只读红线。

**Independent Test**: `ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o -pl oryxos-memory test -Dtest=MemoryToolsTest`

- [x] T004 [P] [US2] 在 `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/tool/MemoryToolsTest.java` 新增 3 项测试（`@Tag("us3-memory")`，使用 `@TempDir`）：
  1. `saveMemory_defaultsToArchivalWhenScopeOmitted`（`@DisplayName("save_memory 缺省 scope 写入归档区")`）：仅传 `content` 省略 `scope` 调用 `SaveMemoryTool.authorize` 与 `execute`，断言返回 `Outcome.SUCCESS`、内容落入 `ARCHIVAL` 且 `CORE` 为空，并立即可被 `RecallMemoryTool` 检出；
  2. `saveMemory_routesExplicitCoreAndArchivalScopes_withoutModifyingUserMd`（`@DisplayName("save_memory 显式路由核心与归档区且不改动只读 USER.md")`）：在工作区写入自定义 `USER.md`，分别以 `scope="CORE"`、`scope="ARCHIVAL"` 调用 `SaveMemoryTool`，断言各自写入对应分区、核心区内容不被 `RecallMemoryTool` 检出、注册凭据在 `authorize` 被 `OryxError("TARGET_DENIED")` 拦截，且 `USER.md` 原文全程未被修改；
  3. `recallMemory_returnsFriendlyMessageOnMissWithoutThrowing`（`@DisplayName("recall_memory 关键词未命中返回友好提示不抛异常")`）：空记忆库与有不相关记忆时调用 `RecallMemoryTool.execute`，断言不抛异常、返回 `Outcome.SUCCESS` 且内容等于 `"No matching archival memory"`；命中时返回包含匹配原文的成功结果。
- [x] T005 [US2] 运行 `oryxos-memory` 定向测试验证 `MemoryToolsTest` 3 项全部通过（红灯当场修）

---

## Phase 4: User Story 3 - 统一记忆门面组合上下文与 Prompt 注入集成 (Priority: P1)

**Goal**: 落地课件命名测试类 `MemoryServiceTest`，钉死 `MemoryService` 组合核心记忆 + 单次会话历史 + 有界归档记忆（不整体无界注入）、`PromptBuilder` 注入集成、不自动保存对话、切换后端无感及凭据防泄露拦截。

**Independent Test**: `ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o -pl oryxos-memory test -Dtest=MemoryServiceTest`

- [x] T006 [P] [US3] 在 `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/MemoryServiceTest.java` 新增 2 项测试（`@Tag("us3-memory")`，使用 `@TempDir`）：
  1. `buildContext_combinesCoreAndSessionHistoryWithoutUnboundedArchival`（`@DisplayName("buildContext 返回核心记忆与会话历史组合且归档区不整体注入")`）：在临时工作区准备真实 `AGENT.md` + `USER.md`、核心记忆、超预算归档记忆（> 预算上限）与会话近期/当前消息，通过 `MemoryService.load(ctx)` + `PromptBuilder.build(...)` 组装 `ProviderRequest`，断言 `SessionHistoryPort` 读取计数严格为 1、`systemPrompt` 包含完整核心记忆与 `USER.md`、`archival` 长度 ≤ 预算上限（最早归档不整体注入）、`orderedMessages` 按序包含近期与当前会话历史，且加载过程不向存储新增任何记忆条目；
  2. `buildContext_isolatesPromptFromBackendChoiceAndBlocksSecrets`（`@DisplayName("MemoryService 门面隔离后端实现并拦截凭据进入上下文")`）：验证同一 `MemoryService` 分别挂载 `MarkdownMemoryStore` 与内存 `LongTermMemoryStore` 桩时上层调用方式与返回上下文结构一致；当底层记忆包含已登记凭据时 `load(ctx)` 抛出 `OryxError("MEMORY_UNAVAILABLE")` 拦截凭据进入模型上下文。
- [x] T007 [US3] 运行 `oryxos-memory` 全部单测验证 `LongTermMemoryTest`、`MemoryToolsTest`、`MemoryServiceTest` 及既有 `MemoryContractTest`、`Mem0ProtocolContractTest`、`MarkdownReadConcurrencyTest` 全部通过（红灯当场修）

---

## Phase 5: User Story 4 - 分组登记与第 22 节课件修订建议文档 (Priority: P2)

**Goal**: 按 Surefire 实测方法名将新增 3 个测试类（8 项用例）精确登记入 `us3-memory` 分组、同步验证文档计数，并沉淀第 22 节课件修订建议文档。

**Independent Test**: `ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o test -Dgroups=us3-memory`

- [x] T008 [US4] 更新 `tools/dev/test-groups.json`，在 `us3-memory` 分组追加 `LongTermMemoryTest`（3 项）、`MemoryToolsTest`（3 项）、`MemoryServiceTest`（2 项）的精确方法清单（总计 20 → 28 项）
- [x] T009 [P] [US4] 更新 `tools/dev/README.md` 与 `specs/001-single-node-agent-runtime/verification.md` 中的 `us3-memory` 分组类清单与用例计数说明
- [x] T010 [P] [US4] 编写 `specs/011-memory-boundary-refactor/lesson-22-revision.md`，逐条覆盖 7 项保留偏差（含课件原写法、现行生产实现、真实代码路径与依据）、3 个验收测试类与既有记忆测试的完整映射表及剩余人工验收项
- [x] T011 [US4] 运行 `./tools/dev/mvnw -B -o test -Dgroups=us3-memory` 验证全部分组用例（28 项）通过且 `test_report_gate.py` 核对零偏差

---

## Phase 6: Polish & Full Gate Verification (S5)

- [x] T012 运行 `./tools/dev/mvnw -B -o spotless:check` 与 `./tools/dev/mvnw -B -o clean verify` 全量构建、静态门禁（Spotless/Checkstyle/P3C/SpotBugs/FindSecBugs/PMD）与前序第 16~20 节全部测试回归
- [x] T013 运行 `./tools/dev/quality-baseline --check-shrink origin/main` 验证质量基线未增加（<= 444 条），并完成 H4 六条全局不变量、`USER.md` 只读核查、模块依赖方向核查与第 22 节交付物存在性逐项自查
- [x] T014 将全量验证输出、3 个 harness 映射核对、交付物存在性核对、H4 自查结论与剩余人工项写入 `specs/011-memory-boundary-refactor/evidence/final-verification.md`

---

## Dependencies & Execution Order

- **Phase 1 (T001)** → 完成后可并行进入 Phase 2、Phase 3、Phase 4
- **Phase 2 (T002 → T003)** — MVP，原样落地课件两个最值钱回归测试与分区/检索边界
- **Phase 3 (T004 → T005)** — 固化显式记忆工具缺省分区、未命中容错与 `USER.md` 只读红线
- **Phase 4 (T006 → T007)** — 固化统一记忆门面 + `PromptBuilder` 集成与后端切换解耦
- **Phase 5 (T008 → T009, T010 并行 → T011)** — 依赖 T003、T005、T007 全部完成
- **Phase 6 (T012 → T013 → T014)** — 依赖全部前序任务完成

## Parallel Opportunities

- Phase 2/3/4 的三个测试类（`T002`、`T004`、`T006`）位于三个独立测试文件，无互依赖，可并行编写。
- Phase 5 中 `T009`（文档计数同步）与 `T010`（`lesson-22-revision.md`）互不冲突，可在 `T008` 后并行完成。

## Implementation Strategy

- **MVP 范围**：Phase 1 + Phase 2（`LongTermMemoryTest`），先钉死“截断只裁归档区_核心记忆一字不能少”与“写入后立刻可读_不允许有缓存”两道最值钱的回归保险。
- **增量交付**：Phase 3 固化 `save_memory`/`recall_memory` 与 `USER.md` 只读红线，Phase 4 固化 `MemoryService` + `PromptBuilder` 门面集成，Phase 5 收口 `us3-memory` 分组门禁与课件修订建议文档，Phase 6 全量门禁验绿。
