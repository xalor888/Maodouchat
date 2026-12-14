# P1-UI-05 深浅色可读性证据

由 Robolectric NATIVE 模式的真实 Compose 绘制生成（`BubbleScreenshotEvidenceTest`，
`MaterialTheme(colorScheme = MaodouDarkScheme/MaodouLightScheme)` +
`LocalChatPalette` 分别提供深/浅 chat palette）。

- `dark-conversation.png`：深色主题会话气泡（入站正文/时间、出站、引用、失败态）。
- `light-conversation.png`：浅色主题会话气泡。
- `dark-image-file-bubbles.png`：深色主题图片/文件气泡（FileMessageRenderer）。

重跑：

```sh
./gradlew :app:testDebugUnitTest \
  --tests 'com.maodouchat.ui.screen.chatdetail.BubbleScreenshotEvidenceTest' \
  --max-workers=2
```
