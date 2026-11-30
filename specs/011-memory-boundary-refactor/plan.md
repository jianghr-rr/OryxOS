# Implementation Plan: Memory 三层记忆边界对齐与验收 harness（对齐第 21/22 节课件与技术方案）

**Branch**: `011-lesson22-memory-boundary` | **Date**: 2026-11-30 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/011-memory-boundary-refactor/spec.md`

## Summary

第 22 节覆盖的 Memory 三层记忆核心生产代码（`MemoryPort`/`LongTermMemoryStore`/`ContextMemory`/`MemoryEntry`/`WriteReceipt` 在 `oryxos-core`；`MemoryService`、`MemoryBackendFactory`、`MarkdownMemoryStore`、`SqliteMemoryStore`、`Mem0MemoryStore`、`MemoryTextCodec`、`SaveMemoryTool`、`RecallMemoryTool` 在 `oryxos-memory`；`JpaMemoryRecordStore` 与 `memory_entries` 手工建表脚本在 `oryxos-storage`；`PromptBuilder`/`ReActLoop` 集成与 `MemoryConfiguration`/`MemoryToolConfiguration` 装配）已在 spec 001~010 落地。对照 `docs/第21节：Memory 原理解析、业界方案与 OryxOS 设计评审.md`、`docs/第22节：Memory 实现与代码讲解.md` 与 `docs/TechnicalSolution.md`（§5、§10），逐条核查生产实现已满足全部四条行为契约（无缓存写后立读、截断只裁归档不伤核心、显式 `scope` 缺省归档、关键词只搜归档且未命中不报错）与 `USER.md` 只读红线，识别出三项交付对齐工作：

1. **补齐课件验收 harness 3 个命名测试类**：在 `oryxos-memory` 新增 `LongTermMemoryTest`、`MemoryToolsTest`、`MemoryServiceTest`（均打 `@Tag("us3-memory")`），将课件给出代码的两个最值钱回归测试（“截断只裁归档区_核心记忆一字不能少”与“写入后立刻可读_不允许有缓存”）原样落地，英文方法名 + `@DisplayName` 保留课件原文，并完整覆盖 4 个坑、`USER.md` 只读、门面单次读历史与 `PromptBuilder` 集成。
2. **测试分组与验证文档同步**：更新 `tools/dev/test-groups.json`（`us3-memory` 分组追加上述 3 类精确方法清单）、`tools/dev/README.md`、`specs/001-single-node-agent-runtime/verification.md`。
3. **第 22 节课件修订建议**：交付 `specs/011-memory-boundary-refactor/lesson-22-revision.md`，逐条记录 7 项保留偏差、真实代码路径、3 个验收测试类与既有契约测试的完整映射。

技术核查见 [research.md](./research.md)，契约与测试映射见 [data-model.md](./data-model.md)，验证命令见 [quickstart.md](./quickstart.md)。

## Technical Context

**Language/Version**: JDK 21 + Spring Boot 3.x（`3.5.16`）+ Spring AI Alibaba（项目锁定 `spring-ai-bom:1.1.8`，已通过 `./tools/dev/mvnw -B -o -pl oryxos-memory dependency:tree` 确认 `oryxos-memory` 离线依赖完整存在）、SQLite + Spring Data JPA。凭证走环境变量占位或受控本地配置（`SecretResolver`），不落明文。SQLite 用手工建表脚本（`V002__memory_entries.sql` 等），不依赖 `hibernate.ddl-auto=update`。

**Primary Dependencies**: `oryxos-memory` 锁定使用 `oryxos-core:1.0.0-SNAPSHOT`、`jackson-databind:2.21.4`、`httpclient5:5.6.5`（含 `slf4j-api:2.0.18`）、`oryxos-storage:1.0.0-SNAPSHOT`（test）、`junit-jupiter:5.12.2`（test）。默认 `md` / `sqlite` 后端零外部服务依赖；不新增、不升级任何第三方依赖（FR-008）。

**Storage**: 默认长期记忆落在工作区 `.oryxos/memory/MEMORY.md`（`MarkdownMemoryStore`）；SQLite 后端复用既有手工建表脚本 `memory_entries` 表；无新增数据库表或迁移脚本。

**Module Placement（按第 22 节与 TechnicalSolution §10）**:
- 全部记忆实现与验收 harness → `oryxos-memory`（`MemoryService`、`MemoryBackendFactory`、`MarkdownMemoryStore`/`SqliteMemoryStore`/`Mem0MemoryStore`、`SaveMemoryTool`/`RecallMemoryTool` 均已就位，本次不改前序公共接口）
- 契约接口（`MemoryPort`、`LongTermMemoryStore`、`ContextMemory`、`MemoryEntry`、`WriteReceipt`、`PromptBuilder`）→ `oryxos-core`（已就位，本次不改动）
- 3 个验收 harness 测试类 → `oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/` 及 `tool/` 子包

**Testing Strategy（按课件“验收 harness”）**:
- 测试策略按课件“验收 harness”执行：`LongTermMemoryTest`、`MemoryToolsTest`、`MemoryServiceTest`（覆盖写后立读无缓存、500 条归档灌满截断只裁归档区核心区一字不动、scope 路由与缺省写归档、recall_memory 只搜归档区且未命中返回友好提示不抛异常、MemoryService + PromptBuilder 组合核心记忆与单次会话历史且归档区不整体注入、`USER.md` 全程只读）。
- 单测默认跑、集成冒烟打 `@Tag("integration")` / `real-mem0` CI 跳过；本次新增 3 类均为 `@TempDir` 离线单测，打 `@Tag("us3-memory")` 纳入 `tools/dev/test-groups.json` 由 `test_report_gate.py` 强制核对；实现完成的定义是 `./tools/dev/mvnw -B -o clean verify` 全绿。

**Constraints & Static Checks**:
- 避开 P3C/ASM 解析不了的 Java 18+ 语法形态（如增强 switch 的 `default ->` 写法），静态检查（Spotless + Checkstyle/P3C + SpotBugs + FindSecBugs + PMD + quality-baseline）是构建门禁。
- 测试方法名全部为英文，课件原文保留在 `@DisplayName` 中。
- 质量基线只减不增（`./tools/dev/quality-baseline --check-shrink origin/main`，当前基线 444 条）。

## Constitution Check

| 原则 | 检查点 | 结论 |
| --- | --- | --- |
| I 单机内核优先 | 核心阶段覆盖统一记忆门面、核心/归档分区、`md`/`sqlite`/自托管 `mem0` 后端与 `save_memory`/`recall_memory` 工具；不做内置向量库、情景记忆、自动提炼、Memory Wiki、记忆压缩或知识图谱 | 通过 |
| II ReAct 与工具执行统一掌控 | `SaveMemoryTool`/`RecallMemoryTool` 实现 `OryxTool` 走统一 `ToolExecutor` 执行链，不引入 Spring AI 自动工具执行 | 通过 |
| III 职责分离 | `MemoryPort`/`LongTermMemoryStore` 在 `oryxos-core`，门面/后端/工具在 `oryxos-memory`，持久化账本实现在 `oryxos-storage`，零循环依赖；`MemoryService` 只读一次 `SessionHistoryPort`，`PromptBuilder` 只消费 `ContextMemory` | 通过 |
| IV 工具操作受控与凭证边界 | `SaveMemoryTool.authorize` 拦截已登记凭据写盘、`MemoryService.load` 拦截凭据进提示词；`MarkdownMemoryStore` 拒绝符号链接越界；`USER.md` 全程只读 | 通过 |
| V 审计与持久化 | 记忆工具调用沿用 `ToolExecutor` → `tool_invocations` 既有审计链；`MEMORY.md` 刷盘+原子替换+校验和防静默清空；SQLite 复用既有手工建表脚本，不新增表 | 通过 |
| VI 可演示可检查 | 新增 3 个课件命名测试类直接覆盖四个坑与全部回归点；真实模型主动 `save_memory` + 新会话核心记忆体感及真实 Mem0 联调归入人工剩余项 | 通过 |
| VII 一致性 | 7 项保留偏差有宪章/技术方案 §5/spec 001~010 依据并沉淀至 `lesson-22-revision.md` | 通过 |

## Project Structure

### Documentation (this feature)

```text
specs/011-memory-boundary-refactor/
├── spec.md
├── plan.md                         # 本文件
├── research.md                     # Phase 0 依赖树与现状核查
├── data-model.md                   # Phase 1 契约与 3 类测试映射
├── quickstart.md                   # Phase 1 验证命令清单
├── checklists/requirements.md
├── evidence/                       # 实施阶段验证证据
├── lesson-22-revision.md           # 实施阶段交付（FR-008）
└── tasks.md                        # 任务拆解
```

### Source Code (repository root)

```text
oryxos-memory/src/test/java/io/github/oryxlabs/oryxos/memory/
├── LongTermMemoryTest.java         # 新：写后立读无缓存 + 500 条归档截断核心一字不动 + scope 路由 + 只搜归档 + 跨重开持久
├── MemoryServiceTest.java          # 新：buildContext 组合核心+单次会话历史+归档有界不整体注入 + PromptBuilder 集成 + 后端切换无感 + 凭据拦截
└── tool/
    └── MemoryToolsTest.java        # 新：save_memory 缺省写归档 + 显式 CORE/ARCHIVAL + recall_memory 命中/未命中不抛异常 + 凭据拒绝 + USER.md 只读

tools/dev/test-groups.json          # 改：us3-memory 追加上述 3 类精确方法清单
tools/dev/README.md                 # 改：同步 us3-memory 说明与类/用例计数
specs/001-single-node-agent-runtime/verification.md  # 改：同步 us3-memory 分组表
```

**Structure Decision**: 不新增或合并 Maven 模块，不改动前序第 16~20 节及 `oryxos-core` / `oryxos-memory` / `oryxos-storage` / `oryxos-boot` 任何生产主代码与公共接口（核查已 100% 满足全部行为契约）；仅在 `oryxos-memory` 补齐 3 个课件验收 harness 命名测试类、同步 `us3-memory` 分组清单与文档、交付第 22 节课件修订建议，保持 100% 行为与源码兼容。

## 实施顺序与依赖

| 阶段 | 内容 | 依赖 | 退出条件 |
| --- | --- | --- | --- |
| S0 基线核查 | 记录 `oryxos-memory` 离线依赖树、当前 `us3-memory` 分组（20 项）与质量基线（444 条）快照 | — | `evidence/baseline-snapshot.md` |
| S1 长期记忆 harness | 落地 `LongTermMemoryTest`（含课件两个最值钱回归测试原样落地 + scope 路由 + 只搜归档 + 重开持久） | S0 | `LongTermMemoryTest` 定向单测全绿 |
| S2 记忆工具 harness | 落地 `MemoryToolsTest`（`save_memory` 缺省写归档、显式 CORE/ARCHIVAL、`recall_memory` 命中与未命中不抛异常、凭据拒绝、`USER.md` 只读） | S0 | `MemoryToolsTest` 定向单测全绿 |
| S3 门面与 Prompt 集成 harness | 落地 `MemoryServiceTest`（组合核心记忆 + 单次会话历史 + 有界归档不整体注入 + `PromptBuilder` 集成 + 后端切换上层无感 + 凭据拦截） | S0 | `MemoryServiceTest` 定向单测全绿 |
| S4 分组与文档同步 | 按实测 Surefire XML 登记 `test-groups.json`（`us3-memory`），同步 `tools/dev/README.md`、`verification.md` 与 `lesson-22-revision.md` | S1~S3 | `test -Dgroups=us3-memory` 全绿且 `test_report_gate.py` 零偏差 |
| S5 全量门禁验收 | 运行 `spotless:check`、`clean verify`、`quality-baseline --check-shrink origin/main`、H4 六条不变量与 `USER.md` 只读自查并写入验收证据 | S4 | 全绿，证据落入 `evidence/final-verification.md` |
