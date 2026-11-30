# Quickstart & Validation Guide: Memory 三层记忆边界对齐（第 22 节）

## 前置环境

```bash
export ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home
cd /Users/jianghaoran/github/OryxOS
```

## 1. 定向运行第 22 节 3 个课件验收 harness 测试类

```bash
./tools/dev/mvnw -B -o -pl oryxos-memory test -Dtest=LongTermMemoryTest,MemoryToolsTest,MemoryServiceTest
```

预期：`LongTermMemoryTest`（3 项）、`MemoryToolsTest`（3 项）、`MemoryServiceTest`（2 项），共 8 项全部通过，0 失败 / 0 错误 / 0 跳过。

## 2. 运行完整 `us3-memory` 测试分组（含测试报告门禁核对）

```bash
./tools/dev/mvnw -B -o test -Dgroups=us3-memory
```

预期：`us3-memory` 分组共 28 项（既有 20 项 + 新增 8 项）全部通过，且 `Test evidence PASS: 28 required cases`。

## 3. 全量门禁构建（格式 / P3C / SpotBugs / FindSecBugs / PMD / 全部前序节回归）

```bash
./tools/dev/mvnw -B -o spotless:check
./tools/dev/mvnw -B -o clean verify
./tools/dev/quality-baseline --check-shrink origin/main
```

预期：`BUILD SUCCESS`，前序第 16~20 节全部回归测试绿，质量基线 ≤ 444 条（只减不增）。

## 4. `USER.md` 只读红线与依赖方向核查

```bash
grep -rn "USER\.md" oryxos-*/src/main/
grep -rn "oryxos\.storage\|oryxos\.boot\|oryxos\.tool" oryxos-memory/src/main/
```

预期：
- `USER.md` 在 `src/main` 仅出现于 `InitCommand` 初始模板与 `AGENT.md` 模板引用，零运行期写入路径；
- `oryxos-memory/src/main` 不反向依赖 `oryxos-storage` / `oryxos-boot` / `oryxos-tool`（无输出）。

## 5. 剩余人工确认项（自动化 harness 覆盖之外）

1. **真实模型端到端体感**：配置真实模型（如 Kimi/DeepSeek）运行 `oryxos chat`，对话中说一句值得长期记住的偏好，确认 Agent 主动调用 `save_memory`；开启新会话，确认系统提示词自动携带核心记忆（“始终在场”体感）。
2. **跨进程重启目检**：重启进程后检查工作区 `.oryxos/memory/MEMORY.md` 文件与记忆内容完整存在。
3. **代码人工复核 `USER.md` 与 `MEMORY.md` 角色分工**：确认 `USER.md` 全程只读、仅 `MEMORY.md` 被 `save_memory` 写入。
4. **自托管 Mem0 真实验收（可选）**：仅在启用 `memory.backend: mem0` 时按 `tools/mem0/README.md` 运行 `-Doryxos.tests.mode=real -Dgroups=real-mem0`。
