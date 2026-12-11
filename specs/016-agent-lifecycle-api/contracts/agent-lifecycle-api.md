# Contract: `/api/v1/agents` 生命周期 REST API

所有端点挂在 `AgentController`（`@RequestMapping("/api/v1")`），统一返回 `ApiResponse<T>` 信封（含 `code`、`message`、`data`、`timestamp`、`traceId`）。

## 端点一览

| 方法与路径 | 说明 | 成功响应 | 错误响应 |
| --- | --- | --- | --- |
| `POST /api/v1/agents` | 创建新 Agent（校验 → 写盘 → 注册 → 定时） | `200 OK` + `ApiResponse<AgentDetail>` | `400`（`AGENT_ALREADY_EXISTS` / `INVALID_INPUT` / `CONFIGURATION_ERROR`）, `500` |
| `GET /api/v1/agents` | 列出所有已定义 Agent | `200 OK` + `ApiResponse<AgentPage>` | `400`, `500` |
| `GET /api/v1/agents/{name}` | 查看单个 Agent 完整定义（含 `skillContent`） | `200 OK` + `ApiResponse<AgentDetail>` | `400`, `404`（`NOT_FOUND`）, `500` |
| `PUT /api/v1/agents/{name}` | 局部更新 Agent 定义与定时调度 | `200 OK` + `ApiResponse<AgentDetail>` | `400`, `404`（`NOT_FOUND`）, `500` |
| `DELETE /api/v1/agents/{name}` | 注销定时 → 移出索引 → 归档目录 | `200 OK` + `ApiResponse<AgentDeleted>` | `400`, `404`（`NOT_FOUND`）, `500` |
| `POST /api/v1/agents/{name}/invoke` | 既有无状态调用（保持不变） | 既有契约不变 | 既有契约不变 |

## 课件示例请求体兼容（`POST /api/v1/agents`）

```json
{
  "name": "daily-greeting",
  "description": "每天早上向团队群问好",
  "trigger": "每天早上定时触发",
  "required_tools": ["notify"],
  "skill_content": "你是团队的晨间助手。被触发时：……",
  "provider": {"name": "deepseek", "model": "deepseek-chat"},
  "tools": ["notify"],
  "mcp_servers": [],
  "schedules": [
    {
      "id": "morning",
      "cron": "0 0 9 * * *",
      "zone": "Asia/Shanghai",
      "message": "到点了，按你的技能说明执行。"
    }
  ]
}
```

## 错误映射（复用 `ApiExceptionHandler`）

- `AGENT_ALREADY_EXISTS` → HTTP `400`
- `INVALID_INPUT` / `INVALID_CONFIG` / `CONFIGURATION_ERROR` → HTTP `400`
- `NOT_FOUND` → HTTP `404`
