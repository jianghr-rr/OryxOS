# Quickstart & Verification Guide: 第 30 节 Web Service 动态管理 Agent

## 1. 离线自动化门禁（Harness 判卷）

```bash
# 运行核心编排与回滚单测
./mvnw test -pl oryxos-core -Dtest=AgentLifecycleServiceTest

# 运行 Web 控制器薄转发与错误信封单测
./mvnw test -pl oryxos-web -Dtest=AgentApiControllerTest

# 运行全量构建、前序回归与静态安全门禁（Spotless/Checkstyle/P3C/SpotBugs/FindSecBugs/PMD）
./mvnw clean verify
```

## 2. 本地手工冒烟（对应课件“五、怎么用，做完怎么验”）

1. 启动服务：`oryxos serve`（默认监听 `http://localhost:8080`）。
2. 通过 REST 创建、查看、更新与删除 Agent：
   ```bash
   curl -X POST http://localhost:8080/api/v1/agents \
     -H 'Content-Type: application/json' \
     -H 'X-Oryx-User-Id: operator' \
     -d @daily-greeting.json
   curl http://localhost:8080/api/v1/agents/daily-greeting
   curl -X DELETE http://localhost:8080/api/v1/agents/daily-greeting \
     -H 'X-Oryx-User-Id: operator'
   ```
3. 检查工作区文件：
   - 创建后检查 `.oryxos/agents/daily-greeting/AGENT.md` 是否与手写格式一致；
   - 删除后检查 `.oryxos/archive/daily-greeting-<timestamp>/AGENT.md` 已归档且历史审计记录可查。
4. 打开管理台 `http://localhost:8080/admin/`，在 **Agent** 页走通“新建 → 查看/编辑 → 删除（二次确认）”全流程。
