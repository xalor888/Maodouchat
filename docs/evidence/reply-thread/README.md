# 回复话题串（reply thread）第一期 · 设备截图

设备：Android 模拟器 `matrixshots`（1080×2400，dpi 420，Android 16），本地 H2 服务端。
账号：新建单设备账号 `threadtest@example.com`（首个设备自动 CONFIRMED；旧 `alex` 账号的
新设备被 `signal_device_pending_approval` 拦截，与本次改动无关）。

1. `01-reply-count-badge.png` — 列表：根消息「Root message」旁徽章显示 `3`（3 条直接回复，收到/发出都算），
   嵌套回复所在消息「Task A」旁徽章显示 `1`；无回复消息不显示徽章（见上方 Root mesag）。
2. `02-long-press-menu.png` — 长按根消息：菜单在「回复」之后紧接新增项「View replies」
   （仅当该消息有回复时出现），之后才是复制类 / AI 类 / 管理类（转发）。
3. `03-thread-view.png` — 点击「View replies」进入全屏话题串：顶部标题 + 回复数 `4`；
   依次展示根消息 + 全部后代回复（按时间升序），第一层回复缩进，嵌套回复（回复「Task A」的
   「Nestd」）再缩进并带层级竖线；底部输入框发送时自动 replyTo 根消息。
4. 串内点任意回复会关闭串并回到主列表定位该消息（scrollTo + 高亮）。
