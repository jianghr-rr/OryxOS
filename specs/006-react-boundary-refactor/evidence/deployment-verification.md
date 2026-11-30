# 线上部署验收

日期：2026-11-24。环境：腾讯云单机，`serve` 进程，工作区 `/var/lib/oryxos/workspace`。

## 部署版本

[PR #8](https://github.com/jianghr-rr/OryxOS/pull/8) 合并后，部署工作流自动发布。

```text
$ readlink /opt/oryxos/current
/opt/oryxos/releases/20261124033747-8e49793
```

`8e49793` 是 PR #8 的合并提交，包含 `18b07e9`（ProfileContext 与第 17 节测试对齐）和 `0b52b9b`（soak 测试桩空闲连接上限）。

合并前，管理台 11:07 的那次运行（会话 `4f16d325-…`）发生在旧版本 `369a611` 上，不计入本节验收。

## 验收结果

| 项目 | 入口 | 结果 |
| --- | --- | --- |
| 单轮 ReAct | `POST /api/v1/agents/weather/invoke`，内容为“北京现在多少度？只查不发通知” | `SUCCEEDED / FINAL_REPLY`；回答给出 Open-Meteo 实时数据（3.5°C，体感 -0.4°C）；按要求未调用 `notify` |
| 多轮续聊 | 会话 `dd50f736-ee90-4533-b72c-2518e4b83f5a`，HTTP 渠道，用户 `lesson17` | 第二轮执行 `eace51a3-…` 为 `SUCCEEDED / FINAL_REPLY`，直接引用第一轮的结果，没有重新询问城市 |
| 工具失败路径 | 同一会话第一轮执行 `86578633-…` | `PARTIAL / UNRESOLVED_TOOL_ERRORS`；回答前加注“仍有未解决的工具错误；模型文字不能证明动作成功”；模型没有编造天气数据 |
| 审计 | `GET /api/v1/executions/86578633-…` | 2 条 `llmCalls`，均为 SUCCESS；同一 `toolCallId` 下有 4 次 `http_get` 尝试，均为 `HTTP_CONNECTION`，`sideEffectState=NONE` |

## 第一轮工具失败的排查

4 次尝试的耗时分别为 6302、5254、5235、5250 ms，与 `runtime.yaml` 中 `tools.http.connect_timeout_seconds: 5` 吻合，说明每次都卡在建立连接的阶段。

约 10 分钟后在服务器上复查：

- `api.open-meteo.com` 只解析出一个 IPv4 地址 `51.81.167.44`，没有 IPv6 记录。
- `curl` 指定该 IP 访问：HTTP 200，建连 0.240 s。
- 用服务同一个 JDK（`/opt/java/jdk-21`）、同一个 `oryxos` 用户做 Socket 探测：建连成功，247 ms。
- 紧接着让 OryxOS 再跑一次：成功，即上文“单轮 ReAct”一行的结果。

结论：失败原因是那段时间服务器到 Open-Meteo 的跨境链路不可达，与本次部署无关。`369a611..8e49793` 之间 `deploy/` 和 `oryxos-tool` 都没有改动。

遗留观察（不在本规格范围内）：连接超时也会显示为“HTTP read failed; no implicit retry was made”，容易误判为读阶段失败。可以另起任务，区分连接失败和读取失败的提示文字，错误码保持不变。

## 未覆盖

- 未在线上验证 `ProfileContext`。主代码中目前没有读取方，它的设置与清理由 `AgentServiceTest` 的 4 项测试保证。
- 本次验收没有触发 `notify`，飞书发送不在本节范围内。
