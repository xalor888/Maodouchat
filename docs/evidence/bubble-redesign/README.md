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
