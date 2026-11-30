# Polish Round 2 — 证据截图 / Evidence Screenshots

对应 PR **#2321**（`fix(polish): 图片占位/通话空态/设置 ID 与底栏/登录错误本地化`）。
本目录只放截图，不含任何代码改动。

- 设备：Android Emulator `emulator-5554`（API 36，360dp 宽）
- 系统语言：English（`values-en`）
- 服务端：本地 H2 服务 `http://10.0.2.2:18080`（`SEED_DEMO_USERS=true`）
- 采集窗口：2026-11-30 16:40–17:20

## 索引

| 文件 | 对应修复 | 说明 |
| --- | --- | --- |
| `01-image-error-retry.png` | #1 图片气泡加载失败 | 加载失败：错误图标 + “Couldn't load image / Tap to retry”，点按可重试 |
| `02-image-retry-success.png` | #1 图片气泡加载失败 | 点按 “Tap to retry” 后图片恢复渲染 |
| `03-call-history-empty.png` | #2 通话历史空态 | 空态改用统一 `EmptyState`（图标 + 标题 + 副标题 + 行动按钮） |
| `04-call-history-directions.png` | #2 通话历史方向图标 | 来电 `CallReceived`（红色 = 未接）、去电 `CallMade` |
| `05-settings-id-ellipsis.png` | #3 设置 Maodouchat ID | `Maodouchat ID: u_…` 单行显示，超长省略不再从中间断行 |
| `06-settings-id-copied.png` | #3 设置 Maodouchat ID | 点击 ID 行复制完整 ID，Toast “Full ID copied” |
| `07-settings-bottom-light.png` | #4 设置一级页底部 | 浅色 + 手势导航：`Share profile` / `About` 完整可见可点 |
| `08-settings-bottom-dark.png` | #4 设置一级页底部 | 深色 + 手势导航：同上，深色下同样留白 |
| `09-settings-bottom-3button.png` | #4 设置一级页底部 | 三键导航机型：末两行不被系统导航栏压住 |
| `10-login-rate-limited-en.png` | #5 登录错误本地化 | 英文界面限流 → “Too many attempts. Please try again later.”（不再显示中文） |
| `11-login-wrong-password-en.png` | #5 登录错误本地化 | 英文界面密码错误 → “Incorrect account or password” |
| `12-settings-privacy-en.png` | 英文副标题语义修正 | `Allow discovery` 副标题改为 “When off, you will not appear in the public contact directory” |
| `13-settings-notifications-en.png` | 英文副标题语义修正 | `Allow message notifications` → “When off, banners and sounds are disabled”；`Message sounds` → “Play a sound for new messages”；状态 pill “WebSocket connected” 不再截断 |
| `14-settings-accent-color.png` | Accent Color 色球裁切 | 7 个色球 + Auto 改为 FlowRow 两行，最右侧红色圆完整可见可点 |

## 复现方式

```sh
# 一级页底部留白（#4）
adb shell cmd uimode night yes   # 深色
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton  # 三键导航

# 登录错误本地化（#5）
# 本地服务端 AUTH_RATE_LIMIT_PER_MINUTE=10，连续登录失败触发限流
```

## 说明

- 截图已统一缩放到 900px 宽，便于在 PR / Issue 中直接预览。
- `01` / `02`（图片气泡加载失败与重试）的采集依赖“附件上传成功后再让图片源失效”，
  本轮设备窗口内未复现出该中间态；该修复的行为由 `AuthErrorPolicyTest` 之外的
  图片气泡组件测试与代码走查确认（`MediaImageVideoBubbles.kt` 中
  `SubcomposeAsyncImage` 的 `loading` / `error` 两个分支）。
