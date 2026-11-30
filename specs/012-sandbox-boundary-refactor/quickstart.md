# Quickstart: Sandbox 模块本地验证命令（第 24 节）

**Feature**: `012-sandbox-boundary-refactor` | **Date**: 2026-11-30

## 前置环境变量

```bash
export ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home
cd /Users/jianghaoran/github/OryxOS
```

## 1. 定向运行本节核心 Harness（秒级）

```bash
./tools/dev/mvnw -B -ntp -pl oryxos-core,oryxos-tool test \
  -Dtest=WhitelistSandboxTest,FileToolsTest,ShellToolsTest,HttpToolsTest,NotifyToolsTest
```

预期：`WhitelistSandboxTest`（6 项）及四类工具测试全部通过，0 失败、0 跳过。

## 2. 运行 `us4-tools` 分组门禁（含测试报告门禁核对）

```bash
./tools/dev/mvnw -B -ntp test -Dgroups=us4-tools
```

预期：`us4-tools` 全部 63 项（原 53 项 + 新增 10 项）通过，`test_report_gate.py` 核对零偏差。

## 3. 全量构建、静态门禁与跨节回归

```bash
./tools/dev/mvnw -B -ntp clean verify
./tools/dev/quality-baseline --check-shrink origin/main
```

预期：全部 9 个模块编译、格式（Spotless）、规约（Checkstyle/P3C）、静态分析（SpotBugs/FindSecBugs/PMD）、前序第 16~22 节全部测试回归与质量基线缩减检查 100% 通过。

## 4. 依赖方向与 H4 不变量快速核查

```bash
# 确认 oryxos-core 未反向依赖 oryxos-tool
grep -rn "oryxos\.tool" oryxos-core/src/main/java/ || echo "OK: no reverse dependency"
# 确认四类涉外工具均调用 sandbox.enforce
grep -rn "sandbox\.enforce" oryxos-tool/src/main/java/
# 确认 ToolExecutor 未被本节修改
git diff origin/main -- oryxos-core/src/main/java/io/github/oryxlabs/oryxos/core/tool/ToolExecutor.java
```
