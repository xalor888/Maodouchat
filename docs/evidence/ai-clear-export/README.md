# AI 会话清空 / 导出手工验收

- 设备：`emulator-5558`（Android 16 / API 36，1080×2424）
- APK：`md-ai-loop-r9-clear-export` debug 构建
- 账号：`alex@example.com`（本机 `10.0.2.2:8080` 种子账号）
- 模型：本机 OpenAI 兼容 mock（`10.0.2.2:18080`），只用于产生一条真实对话。

| 步骤 | 操作 | 结果 | 截图 |
| --- | --- | --- | --- |
| 1 | 发送 `clear-export-test`，点顶栏「更多」 | 菜单出现 Export chat / Clear history | `01-more-menu.png` |
| 2 | 点 Export chat | 系统分享面板，预览为 `**Me** … --- … **Assistant** …` 的 Markdown 文本 | `02-export-share.png` |
| 3 | 更多 → Clear history | 二次确认：删除本机全部消息、会话保留 | `03-clear-confirm.png` |
| 4 | 确认清空 | 消息全部消失，页面回到欢迎页，会话仍然存在 | `04-cleared.png` |
