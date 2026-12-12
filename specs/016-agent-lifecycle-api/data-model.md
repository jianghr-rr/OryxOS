# Data Model: Web Service 动态管理 Agent

## 1. 核心命令与视图对象（`oryxos-core`）

### `AgentLifecycleService.CreateCommand`
| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `name` | `String` | 是 | 匹配 `[a-z0-9][a-z0-9-]{0,63}` |
| `description` | `String` | 否 | 默认 `""` |
| `trigger` | `String` | 否 | 触发说明（供人与 LLM 阅读） |
| `requiredTools` | `List<String>` | 否 | 声明所需工具列表，默认空 |
| `skillContent` | `String` | 是 | `AGENT.md` 任务说明正文（非空） |
| `providerName` | `String` | 否 | 未传时默认取工作区首个可用 Provider |
| `model` | `String` | 否 | 未传时默认取该 Provider 的默认模型 |
| `tools` | `List<String>` | 否 | 授权工具白名单，默认空 |
| `mcpServers` | `List<String>` | 否 | 绑定的 MCP 服务器名称，默认空 |
| `notifyChannels` | `Map<String, NotifyChannelSpec>` | 否 | 通知渠道映射（可选简易 `webhookUrl` 自动映射为 `default` webhook 通道） |
| `defaultTarget` | `String` | 否 | 默认通知目标名 |
| `schedules` | `List<ScheduleSpec>` | 否 | 定时规则列表，默认空 |
| `maxIterations` | `Integer` | 否 | 默认 `10` |
| `maxHistoryTurns` | `Integer` | 否 | 默认 `20` |

### `AgentLifecycleService.UpdateCommand`
- 包含除 `name` 外的全部上述字段，**全部可选**（`null` 表示保留现有值）。

### `AgentLifecycleService.AgentView`
- 对外详情视图：返回 `name`、`description`、`trigger`、`requiredTools`、`skillContent`、`providerName`、`model`、`tools`、`mcpServers`、`notifyChannelNames`、`defaultTarget`、`schedules`、`maxIterations`、`maxHistoryTurns`、`available`、`errorMessage`。

## 2. 状态转换与回滚不变量

### Create 状态机
1. 校验名称格式与重名（`catalog.exists(name)` → 抛 `AGENT_ALREADY_EXISTS` / 400，**零文件写入**）。
2. 序列化规范 `AGENT.md` 并写入工作区（`store.write(name, markdown)`）。
3. 注册进运行态目录（`catalog.register(file)`，复用 `AgentDefinitionReader.derive` + 工具/定时校验）。
4. 若 `schedules` 非空，调用 `scheduler.registerProfile(profile)`。
- **失败回滚**：步骤 3 或 4 抛出任意 `RuntimeException` → 立即调用 `store.delete(file)` 并清理可能写入的目录条目 `catalog.remove(name)`，原异常上抛。

### Update 状态机
1. 检查存在性（不存在 → 抛 `NOT_FOUND` / 404）。
2. 读取现有 `AGENT.md` 备份，合并非空字段生成新 `AGENT.md`。
3. 写入新文件 → `catalog.register(file)`；若失败则回写备份文件并上抛。
4. 若 `schedules` 发生变化：先 `scheduler.unregisterProfile(previous)`，再若新 `schedules` 非空调用 `scheduler.registerProfile(updated)`；若注册失败则回滚文件、目录与原调度。

### Delete 状态机（严守时序）
1. 检查存在性（不存在 → 抛 `NOT_FOUND` / 404）。
2. `scheduler.unregisterProfile(existing)` — 先停定时句柄。
3. `catalog.remove(name)` — 再移出运行态目录。
4. `store.archive(name)` — 最后将 `.oryxos/agents/<name>/` 整体移入 `.oryxos/archive/<name>-<timestamp>/`。
