# AI 消息操作手工验收（引用 / 重新生成 / 编辑重发）

- 设备：`emulator-5558`（Android 16 / API 36，1080×2424）
- APK：`md-ai-loop-r9-message-actions` debug 构建
- 账号：`alex@example.com`（本机 `10.0.2.2:8080` 种子账号）
- 模型：本机 OpenAI 兼容 mock（`10.0.2.2:18080`），回复带「第 N 次回复」计数，
  用于区分重新生成/编辑重发是否真的换了答案；不代表真实模型质量。
- 交互：`adb shell input swipe x y x y 1200` 模拟长按。

## 步骤与结果

| 步骤 | 操作 | 结果 | 截图 |
| --- | --- | --- | --- |
| 1 | 长按助手回复 | 菜单出现 Quote / Regenerate | `01-longpress-menu.png` |
| 2 | 点 Quote | 输入栏上方出现引用条（内容 + 取消） | `02-quote-chip.png` |
| 3 | 输入 `please-explain` 发送 | 用户气泡为 `> 收到：…` + 空行 + 提问；模型收到引用上下文 | `03-quoted-sent.png` |
| 4 | 长按该回复 → Regenerate | 旧回复被替换为「第 1 次回复」，历史仍为 4 条，没有重复提问 | `04-regenerated.png` |
| 5 | 长按用户消息 → Edit and resend | 输入栏预填原句，显示「Editing this message」 | `05-editing-prefill.png` |
| 6 | 改动后发送 | 原用户消息被改后的句子替换，后续轮次重新生成（「第 2 次回复」），历史仍为 4 条 | `06-edited-sent.png` |

## 结论

三条操作都真实生效：引用进入模型上下文；重新生成与编辑重发都先截断旧轮次再重问，
不会留下重复提问或孤儿工具回执。
