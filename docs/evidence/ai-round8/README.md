# 第 8 轮 AI PR 手工验收（第 9 轮补做）

设备：`emulator-5558`（Android 模拟器），APK 由 `origin/main` + #2463/#2464/#2465/#2466 四个分支本地合并构建（`assembleDebug`）。
模型侧用本机 mock（OpenAI Chat Completions 兼容，`http://10.0.2.2:18080/v1`）模拟工具调用、500 重试与断网。
聊天服务仍是共享的 `10.0.0.145:8080`（该实例为旧构建，无 `/api/ai/settings`，因此 #2463 只验到本机持久化，见下）。

| 项 | 验证内容 | 结果 | 截图 |
| --- | --- | --- | --- |
| #2463 | 改系统提示词 → 保存 → `force-stop` 重启 App → 再次打开 AI 设置 | 提示词仍在（`r9-prompt-keep`），本机持久化通过 | `round8-settings-persist.png` |
| #2463 | 跨设备云同步 | **未验**：共享 8080 为旧构建，`GET /api/ai/settings` 返回 404；客户端 push 为 best-effort，静默失败 | — |
| #2464 | 一轮含工具调用后底部轨迹条 | 显示「本轮 1.0s · 1 个工具 · 2 次请求」+ 工具行 `list_chats 5ms`，与 mock 请求数一致 | `round8-trace-strip.png` |
| #2464 | 调试模式 → 查看轨迹 | 请求体（含 53 个工具目录）、响应、工具参数/结果均可见 | `round8-debug-dialog.png` |
| #2464 | 失败/重试轮次的轨迹 | **缺陷**：重试会重置 turn，第一次失败请求不计入请求数；轮次结束后「本轮」耗时继续累加（见 PR 评论） | — |
| #2465 | 上游 500 / 断网时重试提示 | 输入区上方出现「正在重试（第 1 次）」，发送键变红色停止键；mock 收到两次请求（间隔 1.3s，含 800ms 退避）后成功 | `round8-retry-banner.png` |
| #2466 | 首次使用（有开关+授权、未配模型）进入助手 | 欢迎页出现三步引导 + 「打开设置」；点按跳转到 AI 与隐私，安全文案变为「尚未配置本机模型」 | `round8-onboarding.png` |
| #2466 | 配好模型后 | 引导不再出现 | — |

## 环境说明

- 未改 `AgentSessionEngine.kt` / `MaodouAgentService.kt` / `ui/screen/chatdetail` / `ui/screen/chatlist`。
- 共享 8080 进程只读，未重启、未改数据。
- 验收中另见一次冷启动后底部胶囊导航条未绘制（`dockProgress=0`），再启一次恢复；该路径与四个 PR 改动无关，未动布局代码。
