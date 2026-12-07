# Quickstart & Validation Guide: 插件化 Agent 与运行时注册

## 1. 运行本节验收 harness（离线单测，毫秒级）

```bash
mvn -pl oryxos-core test -Dtest=ProfileRegistryRuntimeTest,AgentSchedulerRegisterTest,SkillConsistencyTest
```

预期结果：3 个测试类全部通过（0 failures, 0 errors）。

## 2. 全量门禁验证（含前序 16~26 节回归 + 静态检查 + 安全检查）

```bash
mvn clean verify
```

预期结果：所有 9 个模块编译、单测、Spotless/Checkstyle/P3C/SpotBugs/FindSecBugs/PMD 全部通过。

## 3. 手动路径体验（`daily-greeting` 示例 Agent）

1. 将示例目录复制到你的工作区：
   ```bash
   cp -r examples/agents/daily-greeting ~/.oryxos/agents/daily-greeting
   ```
2. 按实际环境配置 `TEAM_WEBHOOK_URL` 环境变量与工作区 `runtime.yaml` 中的 Provider/HTTP 白名单，并在需要定时运行时将 `schedules[0].enabled` 改为 `true`。
3. 重启服务后检查：
   ```bash
   oryxos profile list
   ```
   确认 `daily-greeting` 出现在列表与 `GET /api/v1/agents` 中；修改 `AGENT.md` 正文问候风格后无需重启，下次触发立即生效。
