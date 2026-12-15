# 消息气泡重做（对标 Murexide）— 数值与截图

分支：`xalor888/md-bubble-ui`，base `origin/main` @ `2ac701ceb`。

## 数值对比

| 项目 | 改前 | 改后 | 来源 |
|---|---:|---:|---|
| 组首上沿（对方左上 / 自己右上） | 15dp | 15dp | `BubbleShapes` 主题值 |
| 组中同侧贴近角 | 3dp（且首尾判定反向） | **6dp** | `MaodouDesign.Radius.xs` |
| 组尾下沿（对方左下 / 自己右下） | 3dp | **15dp** | `BubbleShapes` 主题值 |
| 组内相邻气泡垂直间距 | 2dp（1dp+1dp） | **0dp** | `bubbleVerticalPaddingFor` |
| 跨组相邻气泡垂直间距 | 7dp（5dp+1dp+1dp） | **4dp**（2dp+2dp） | `MaodouDesign.Spacing.xxs` |
| 头像与气泡水平间距 | 8dp | **4dp** | `MaodouDesign.Spacing.xs` |
| 引用块左侧竖线 | 2dp | **3dp** | `MaodouDesign.Stroke.actionProgress` |
| 引用块圆角 | 8dp | **6dp** | `MaodouDesign.Radius.xs` |
| 引用块内边距 | 8dp × 4dp | 8dp × 4dp | `Spacing.sm` / `Spacing.xs` |
| 引用块取色 | 固定 primary | **7 色稳定哈希**（`telegramSenderAccent`） | 按发送者名 |
| 时间 / 状态图标 | 时间内嵌，状态在气泡外 | **同气泡 footer：时间 + 状态图标** | 五种气泡统一 |
| 失败重试 | 长按重试 | **失败图标可点重试** | `onStatusClick` → `onLongPress` |
| 入场动效 | 两条 `Animatable` + tween | **单一 `graphicsLayer` + spring** | `ChatMessageRow` |

连发窗口：同一发送者、**2 分钟**、同一天；换人 / 跨天 / 回复消息首条断开。

## 硬编码 dp 棘轮

```text
chatdetail/**            21 -> 17  （-4）
六个气泡文件            4 -> 4    （新增 0）
```

## 截图

Robolectric NATIVE 绘制（`BubbleScreenshotEvidenceTest` / baseline worktree 同源测试）：

| 改前 | 改后 |
|---|---|
| `before/01-conversation.png` | `after/01-conversation.png` |
| `before/02-image-file-bubbles.png` | `after/03-image-file-bubbles.png` |
| `before/03-light-conversation.png` | `after/04-light-conversation.png` |
| `before/04-device-before.png`（真机 `68d27120`） | 设备侧 after 阻塞，见下 |

## 设备阻塞（如实记录）

- 物理机 `68d27120`：MIUI 16KB 兼容弹窗、Sogou IME 建议条吞输入、切后台时被
  其他应用（QQ/Matrix）抢占；只稳定拿到改前真机截图。
- 模拟器 `emulator-5558`：多次出现整屏黑、`Real-time connection unavailable` 重连循环，
  无法稳定复现同一段对话。
- 因此改后证据使用 Robolectric NATIVE 真实 Compose 绘制；未声称设备侧已验证。

## 回归测试

- `BubbleGroupingRenderTest`：三条连发只有首条大圆角 / 跨 2 分钟断开 /
  回复首条断开 / 引用块名字与两行截断 / 失败图标可点重试 / 组内 0dp、跨组 4dp。
- `BubbleGeometryParityTest`：15dp / 6dp / 15dp 三档圆角。
- `BubbleShapeReuseTest`：形状按「主题 + 本人 + 组首尾」复用。

## 设备复测（emulator-5558，2026-12-15）

- 设备事实：`emulator-5558`（AVD `test`，API 36 headless，`wm size` 1080×2424 / `wm density` 420，
  `sys.boot_completed=1`）；复用现有 `launchctl` 托管实例，未自启模拟器。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，来源 commit `f5c16e671`（main），
  sha256 `3feda9032db027f481253da190845cc19b0e2cca38dbbfdd8d4b06e32f80f282`，
  安装命令 `adb -s emulator-5558 install -r app/build/outputs/apk/debug/app-debug.apk`。
- 服务端：本机 `PORT=18081`（H2 内存库，`SEED_DEMO_USERS=true`），宿主 `8080 → 18081` 转发，
  App 经默认 `http://10.0.2.2:8080` 访问。双账号 E2E：`pm create-user` + `am switch-user`
  使用 Android User 0（`u1`）与 User 10（`u3`），各自保留独立设备密钥；两台设备均为 CONFIRMED。
- 截图命令：`adb -s emulator-5558 exec-out screencap -p > <file>`（截图前已执行
  `adb -s emulator-5558 shell wm size reset && adb -s emulator-5558 shell wm density reset`）。

| 文件 | 内容 |
|---|---|
| `device-after/01-own-messages.png` | 自己发送的气泡（右侧，u1 视角） |
| `device-after/02-other-messages.png` | 对方发送的气泡（左侧，u3 视角） |
| `device-after/03-consecutive-three.png` | 同一发送者连发三条（第一条大圆角、中间 6dp、末条大圆角） |
| `device-after/04-reply-quote.png` | 回复引用块（发送者名 + 单行截断 + 左侧竖线） |

## 气泡 Chrome 统一（2026-12-15，`xalor888/md-bubble-chrome`）

分支：`xalor888/md-bubble-chrome`，已 rebase 到 `origin/main` `7a79c837e`（原始分支 base
`4e96d05a0`）。
目标：文本 / 图片视频 / 语音 / 贴纸 / 文件五种气泡的状态行与引用块统一走
`UnifiedBubbleChrome`；`MessageStatusIcon` 与贴纸入场动效改为 `graphicsLayer`
绘制阶段读取单驱动（列表级 `BubbleMotion` + 行级单一入场 `Animatable`）。

### 设备与账号

- 设备：`emulator-5558`（AVD `test`，API 36，1080×2424 / 420dpi）。每张截图前执行
  `adb -s emulator-5558 shell wm size reset && adb -s emulator-5558 shell wm density reset`。
- 服务端：本机 `18081`（H2 内存库、`SEED_DEMO_USERS=true`），宿主 `8080 → 18081` 转发。
- 双账号：Android User 0 登录 `u4`（Elena Rodriguez，深色主题）；User 10 登录
  `u5`（Sarah Jenkins，浅色主题）。两账号均为首设备自动 `CONFIRMED`。
- 同一会话由 `u5` 先发 `Hi Elena`，`u4` 连发 3 条文本、图片、贴纸、文件、2 秒语音，
  并长按 `Hi Elena` 回复 `This is a reply to your greeting`。
- APK：before 为 `4e96d05a0` 构建（sha256 `f0fc6c387951fb538bcf237b1f69b3b7789d1cb690638af0f8ad1f5a06bea194`）；
  after 为 rebase 后本分支构建（sha256 `0949910f702996d0dedfa44c1baf701f8bda71dc73fa869f3486a0cd25752f78`）。
  均用 `adb -s emulator-5558 install -r` 覆盖安装，保留同一会话数据。

### 前后截图

| before | after | 内容 |
|---|---|---|
| `chrome-before/01-burst-text.png` | `chrome-after/01-burst-text.png` | 深色会话：`Hi Elena` + 连发文本气泡（after 同时可见 reply-thread 回复数徽章 `1` 与统一 footer 共存） |
| `chrome-before/02-image-sticker.png` | `chrome-after/02-image-sticker.png` | 图片（含右下角时间/状态胶囊）+ 贴纸 + 文件卡片 |
| `chrome-before/03-file-voice-reply.png` | `chrome-after/03-file-voice-reply.png` | 文件卡片 + 语音（时长/未播点/倍速/听筒/状态）+ 引用回复块 |
| `chrome-before/04-incoming-bubbles.png` | `chrome-after/04-incoming-bubbles.png` | 浅色对方视角：文本 / 图片 / 贴纸 / 文件 / 语音 / 引用回复全部为左侧接收气泡 |

说明：before 截图中部分文本/贴纸处于「乐观发送 + 回显」并存状态（带转圈的重复气泡）；
升级 after APK 后本地状态收敛，after 截图中同一内容只保留已送达气泡。两张前后图覆盖的
会话内容、消息类型、引用关系一致；差异主要来自 chrome 统一（引用块样式/宽度、状态行
取色与顺序、图片/贴纸状态行等）。

### 数值与回归

- 冷组合 scope：`ChatDetailTimelineItem` **33**（上限 33）、`MessageBubble` **14**（上限 14）、
  `ChatMessageRow` **15**（上限 15）；棘轮未放宽。
- `ClientArchitectureTest` 热点上限（两份 map 同步收紧，相对最新 `origin/main`）：
  `TextMessageBubble.kt` 457 → **414**，`MediaVoiceBubble.kt` 436 → **429**，
  `ChatMessageRow.kt` 391 → **329**。
- 硬编码 dp（`\b[0-9]+(\.[0-9]+)?\.dp\b`）：六个气泡文件 **4 → 3**；本轮改动气泡文件合计
  **18 → 17**；`ui/component` **106 → 105**；`chatdetail` **16 → 16**；`app/src/main`
  **451 → 450**（均相对最新 `origin/main`）。
- 未修改 `app/lint-baseline.xml`。
- 设备截图验证的是静态渲染（五类气泡、引用块、连发分组、双主题）；滚动流畅度未在模拟器上
  做帧耗时测量，动效路径由 `BubbleChromeUnificationTest`（无逐行 `animate*AsState` /
  `rememberInfiniteTransition`）与 `ChatDetailRowCompositionBudgetTest` 覆盖。
