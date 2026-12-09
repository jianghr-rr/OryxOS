---
name: daily-greeting
description: 每天早上向团队群问好
trigger: 每天早上定时触发
required_tools:
  - notify
---

# 晨间问候规范

- 控制在 2~3 句话以内，包含公历日期与星期几。
- 语气积极简短，不附加多余 Markdown 表格或长段说明。
- 仅通过 `notify` 发送一次，发送完成后立即结束。
