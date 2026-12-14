# AI 会话列表手工验收（第 7 轮）

- 设备：`emulator-5558`（Android 16 / API 36，pixel_9_pro，1080×2424）
- APK：`app-debug.apk`，分支 `md-ai-loop-r9-session-list`，`feat(ai): AI 会话列表…`（#2459）
- 账号：`alex@example.com`（本机 `10.0.2.2:8080` 开发服务端种子账号）
- 模型：本机 OpenAI Chat Completions mock（`10.0.2.2:18080`），只用于把消息灌进会话，
  回复内容是固定的 `收到：<提问>`，不代表真实模型质量。
- 交互方式：`adb shell input` 真实点按 + `uiautomator dump` 读取控件边界与文案；
  截图均来自该模拟器。

## 步骤与结果

| 步骤 | 操作 | 结果 | 截图 |
| --- | --- | --- | --- |
| 1 | 设置 → AI 和隐私 → 打开助手 | 进入欢迎页 | — |
| 2 | 发送 `hello-session-A` | 用户消息 + 助手回复写入会话 A | `02-session-b.png` 之前的线程 |
| 3 | 顶栏「新对话」+ 发送 `project-B-notes` | 新建会话 B，B 成为当前会话 | `02-session-b.png` |
| 4 | 打开「历史会话」 | 两条会话，B 在上、A 在下，当前标记在 B | `03-history-two.png` |
| 5 | 点 A 行切换 | 列表关闭，线程切到 A，消息为 `hello-session-A` | `04-switched-to-a.png` |
| 6 | 重命名 A → `Renamed-A` | 列表立即显示新名，当前标记保留 | `05-renamed.png` |
| 7 | 搜索 `project` | 只剩 B（标题命中） | `06-search-title.png` |
| 8 | 搜索 `hello-session` | 只剩 Renamed-A（正文命中，标题不含该词） | `07-search-body.png` |
| 9 | 删除 B → 确认 | 列表只剩 Renamed-A；确认框文案为「不可恢复」 | `08-delete-confirm.png` `09-deleted.png` |
| 10 | 删除最后一个会话 | 自动新建空会话，标记为当前，显示「暂无消息」 | `10-delete-last-fallback.png` |

## 手工验收发现并修复的 UI 缺陷

1. **一分钟内显示 `0 minutes ago`**（`01-history-single.png` 同批次旧构建）。
   `DateUtils` 在 1 分钟内给不出自然文案，英文界面直接显示 0 分钟。
   修复：`AgentSessionRecency.isJustNow` + 新文案 `ai_session_time_just_now`（刚刚 / Just now）。
   修复后：`12-fixed-just-now.png`。
2. **英文界面显示中文默认标题「新对话」**（`10-delete-last-fallback.png`）。
   默认标题是 domain 常量 `AgentSessionTitlePolicy.DEFAULT_TITLE = "新对话"`，列表直接渲染。
   修复：`isDefaultTitle()` 命中时改用 `agent_new_session` 文案（New chat / 新对话）。
   修复后：`11-fixed-empty-history.png`。
3. **生成中切换/删除会话静默失败**（旧代码 `switchSession` 返回 false 后仍然关闭弹层）。
   修复：切换返回 false 时保留弹层并提示「正在生成回复，稍后再切换或删除会话」；
   删除失败同样提示。修复后：`13-busy-switch-rejected.png`（慢请求进行中点另一会话）。
