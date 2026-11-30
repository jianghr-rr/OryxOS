# Quickstart & Verification Guide: 定时任务模块边界对齐（第 25 节）

**Branch**: `013-lesson25-scheduler-boundary` | **Spec**: [spec.md](./spec.md) | **Plan**: [plan.md](./plan.md)

## 前置环境变量

```bash
export ORYXOS_JAVA_HOME=/Users/jianghaoran/jikeshijian/.oryxos-course/tools/jdk-21.0.13+9/Contents/Home
```

## 1. 只跑第 25 节新增核心单测（秒级离线回归）

```bash
# 核心模块 AgentSchedulerTest（6 项）
./tools/dev/mvnw -B -ntp -pl oryxos-core test -Dtest=AgentSchedulerTest

# 启动模块 SpringScheduleAdapterTest（2 项）
./tools/dev/mvnw -B -ntp -pl oryxos-boot test -Dtest=SpringScheduleAdapterTest
```

预期：`AgentSchedulerTest` 6 项全绿、`SpringScheduleAdapterTest` 2 项全绿，0 跳过。

## 2. 跑 `us5-schedules` 分组门禁（26 项）

```bash
./tools/dev/mvnw -B -ntp test -Dgroups=us5-schedules
```

预期：`AgentSchedulerTest`（6）+ `SpringScheduleAdapterTest`（2）+ `ScheduleIntegrationTest`（16）+ `ScheduleStorageContractTest`（2）共 26 项全部通过，测试报告门禁零偏差。

## 3. 全量构建与静态/安全门禁（含前序 16~24 节全部回归）

```bash
./tools/dev/mvnw -B -ntp clean verify
./tools/dev/quality-baseline --check-shrink 012-lesson24-sandbox-boundary
```

预期：`BUILD SUCCESS`（Spotless / Checkstyle / P3C / SpotBugs / FindSecBugs / PMD / Surefire 全部通过），质量基线零增长。

## 4. 架构依赖与 H4 不变量快速核查

```bash
# 确认 oryxos-core 零 Spring 编译依赖
grep -rn "org.springframework" oryxos-core/src/main/ || echo "CLEAN: no Spring in oryxos-core main"

# 确认无明文密钥写入
grep -rnE "(sk-[A-Za-z0-9]{16,}|ghp_[A-Za-z0-9]{20,})" oryxos-core/src/ oryxos-boot/src/ || echo "CLEAN: no plaintext secrets"
```

## 5. 剩余人工验收项（课件第五部分）

自动化 harness 已覆盖注册 cron+时区、防重叠跳过、异常不外抛+脱敏日志+锁释放（二进宫）、固定调度身份进入 `AgentService` 以及跨 JVM 重启恢复。以下三项需维护者手工体感确认：
1. **真实每分钟到点触发**：在测试工作区的 `AGENT.md` 中配置每分钟 cron（如 `0 * * * * *`），以 `oryxos serve` 启动并真实等待一个整分触发，核查 SQLite 中 `scheduled_tasks`、`task_executions`、`llm_calls`、`tool_invocations` 记录齐全。
2. **改 cron 免编译重启生效**：修改 `AGENT.md` 中 `schedules[].cron` 后直接重启服务，确认不经重新编译即按新 cron 触发。
3. **端到端预演**：用真实 Provider 走通“到点触发 → ReAct 循环 → 工具调用/通知 → 落审计表”，为第 31 节两个定时 Demo 踩实底座。
