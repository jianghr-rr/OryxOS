# Baseline Snapshot: 第 22 节 Memory 边界对齐（011-memory-boundary-refactor）

**Date**: 2026-11-30
**Branch**: `011-lesson22-memory-boundary`（基于 `origin/main` `95421cb`）

## 1. `oryxos-memory` 离线依赖树

命令：`ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o -pl oryxos-memory dependency:tree`

```text
io.github.oryx-labs:oryxos-memory:jar:1.0.0-SNAPSHOT
+- io.github.oryx-labs:oryxos-core:jar:1.0.0-SNAPSHOT:compile
+- com.fasterxml.jackson.core:jackson-databind:jar:2.21.4:compile
|  +- com.fasterxml.jackson.core:jackson-annotations:jar:2.21:compile
|  \- com.fasterxml.jackson.core:jackson-core:jar:2.21.4:compile
+- org.apache.httpcomponents.client5:httpclient5:jar:5.6.5:compile
|  +- org.apache.httpcomponents.core5:httpcore5:jar:5.5:compile
|  +- org.apache.httpcomponents.core5:httpcore5-h2:jar:5.5:compile
|  \- org.slf4j:slf4j-api:jar:2.0.18:compile
+- io.github.oryx-labs:oryxos-storage:jar:1.0.0-SNAPSHOT:test
\- org.junit.jupiter:junit-jupiter:jar:5.12.2:test
```

## 2. `us3-memory` 分组基线

命令：`ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home ./tools/dev/mvnw -B -o test -Dgroups=us3-memory`

- 结果：`BUILD SUCCESS`（9.750 s）
- 门禁输出：`Test evidence PASS: 20 required cases; run f907de34-78f5-422f-b668-6ff6cbbddd7e`
- 当前覆盖类：`SessionContractTest`（5）、`Mem0ProtocolContractTest`（6）、`MemoryContractTest`（6）、`MemoryFacadeIntegrationTest`（3）

## 3. 质量基线现状

- `config/quality/baseline.json`：`entries = 444`（`baseCommit = 5b288bad98b64c3e7a3217034615e76f681b7d14`）
