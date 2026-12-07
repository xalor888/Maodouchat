# Telegram 可量化规格对照与差距报告（W25A）

> 本轮只做「抽取 + 出差距报告」，**未修改任何生产代码**，**未运行 Gradle**，**未使用模拟器**。
> 基线：`origin/main` @ `84a371bb4`，分支 `docs/telegram-parity-report`。
> Telegram 参考源码：`reference/Telegram`（Telegram Messenger for Android v13.0.2，只读）。参考路径前缀统一记作 `reference/Telegram/TMessagesProj/src/main/java/org/telegram/`（下表简写为 `TG:`），Maodouchat 路径前缀统一记作 `app/src/main/java/com/maodouchat/`（下表简写为 `MD:`；少数例外如 `MD:app/build.gradle.kts:334` 为仓库根相对路径）。

## 阅读口径

- **单位**：Telegram 源码用 dp 字面量（`dp(x)`），Maodouchat 用 Compose 的 `.dp` / `.sp`。本文所有数字按 dp/sp 语义直接比较，**不做密度换算**。
- **行号可追溯**：表 1 每一行的 Telegram 侧与 Maodouchat 侧都给出 `文件:行号`。写不出行号的一律标 **未定位**，不写进结论。
- **只对齐几何与节奏**：颜色、图标、字体、字符串 **不作为目标值**。颜色一栏只记「是否一致 / 差异性质」，不抄具体色值。
- **判定口径**：`一致`（量值相同）→ `轻微`（≤2dp / ≤1sp）→ `需调整`（几何错位或量值明显不同）→ `明显`（观感级差）→ `结构差异`（交互模型不同）→ `未对齐`（缺项）→ `未定位`（找不到可引用的行号）。
- **Telegram 侧分档规则**：凡 Telegram 按屏幕尺寸分档的规格，本表给出「分档规则 + 阈值」，不只给一个数。

> **第 14 轮（2026-12-08）复核结论**：表 1 的「Maodouchat 当前值」列写在 W25A 抽取时，之后 A/B/C 三组
> 已分批落地（`#2341`、`#2349`、`#2371`、`#2376`、`#2422`、`#2423`）。因此该列多数已过期，
> **实测现值以本文末尾「第 14 轮复核」一节为准**。复核同时发现 3 处「表与源码冲突」，
> 已在同一节按 `文件:行号` 写明，后续排期不要按旧表改。

## 表 1：可量化规格对照

### A. 会话列表（`ui/screen/chatlist/**`）

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 会话行高（单行副标题） | 70dp（`heightDefault`）；测高处 `dp(heightDefault)` | TG:`ui/Cells/DialogCell.java:172`、TG:`ui/Cells/DialogCell.java:999` | 72dp（头像 52dp + 上下内边距 10dp×2），非固定值 | MD:`ui/screen/chatlist/ChatListComponents.kt:145`、MD:`ui/component/Avatar.kt:48` | +2dp | 收到 70dp（内边距 10→9dp，或头像 52→50dp） | 轻微 |
| 会话行高（双行副标题） | 无对应模式（TG 副标题恒为 1 行） | TG:`ui/Cells/DialogCell.java:172` | 85dp（标题 22sp + 间隔 3dp + 副标题 2×20sp + 内边距 20dp） | MD:`ui/screen/chatlist/ChatListComponents.kt:222`、MD:`ui/screen/chatlist/ChatListComponents.kt:203` | 结构不同 | 见表 2「副标题允许两行」 | 结构差异 |
| 会话行高（TG 三行模式） | 76dp（`heightThreeLines`，`SharedConfig.useThreeLinesLayout` 时启用） | TG:`ui/Cells/DialogCell.java:173`、TG:`ui/Cells/DialogCell.java:999` | 无三行模式开关 | — | 缺 | 见表 3 | 未对齐 |
| 头像尺寸 | 56×56dp | TG:`ui/Cells/DialogCell.java:2449` | 52dp（`AvatarSize.CHAT_LIST`） | MD:`ui/component/Avatar.kt:48`、MD:`ui/screen/chatlist/ChatListComponents.kt:160` | −4dp | 提到 56dp | 需调整 |
| 头像圆角 | `setRoundRadius(dp(26))`（近圆形） | TG:`ui/Cells/DialogCell.java:700` | `CircleShape` 圆形 | MD:`ui/component/Avatar.kt:85` | 形状一致，值不同 | 保持圆形 | 一致 |
| 头像左边距 | 11dp（`avatarStart`） | TG:`ui/Cells/DialogCell.java:170` | 14dp（行整体 `padding(horizontal = 14.dp)`） | MD:`ui/screen/chatlist/ChatListComponents.kt:145` | +3dp | 收到 11dp | 轻微 |
| 头像与文本列间距 | 16dp（`messagePaddingStart` 72dp − 头像 56dp） | TG:`ui/Cells/DialogCell.java:171`、TG:`ui/Cells/DialogCell.java:2449` | 12dp | MD:`ui/screen/chatlist/ChatListComponents.kt:163` | −4dp | 提到 16dp | 需调整 |
| 标题字号 | 17dp，加粗 | TG:`ui/Cells/DialogCell.java:1252`、TG:`ui/ActionBar/Theme.java:7812` | 16sp（`titleMedium`），行内再覆写为 SemiBold | MD:`ui/screen/chatlist/ChatListComponents.kt:168`、MD:`ui/theme/MaodouDesign.kt:119` | −1sp，字重 Medium→SemiBold | 提到 17sp | 轻微 |
| 副标题字号 | 16dp | TG:`ui/Cells/DialogCell.java:1254` | 14sp（`bodyMedium`） | MD:`ui/screen/chatlist/ChatListComponents.kt:220`、MD:`ui/theme/MaodouDesign.kt:122` | −2sp | 提到 16sp | 明显 |
| 时间戳字号 | 12dp | TG:`ui/ActionBar/Theme.java:7897` | 11sp（`labelSmall`） | MD:`ui/screen/chatlist/ChatListComponents.kt:195`、MD:`ui/theme/MaodouDesign.kt:126` | −1sp | 提到 12sp | 轻微 |
| 时间戳位置 | 右上角：`timeTop = dp(13)`，右边距 `dp(15)` | TG:`ui/Cells/DialogCell.java:2433`、TG:`ui/Cells/DialogCell.java:2270` | 与标题同行右对齐（标题与时间之间 `Spacer(6.dp)`） | MD:`ui/screen/chatlist/ChatListComponents.kt:193`、MD:`ui/screen/chatlist/ChatListComponents.kt:195` | 垂直位置未定（MD 无独立 timeTop） | 对齐 13dp 顶部偏移 | 轻微 |
| 未读徽章形状 | 全圆角胶囊：`drawRoundRect(rect, rect.height()/2f, ...)` | TG:`ui/Cells/DialogCell.java:4574` | M3 `Badge` 默认圆角矩形 | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:106` | 形状不同 | 改为 `RoundedCornerShape(percent = 50)` | 需调整 |
| 未读徽章高度 | 20.666dp（`BADGE_SIZE`） | TG:`ui/Cells/DialogCell.java:1230` | M3 `Badge` 规范高度 20dp（仓库内未显式声明） | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:106` | ≈0.7dp | 保持 | 一致 |
| 未读徽章文字字号 | 13dp，加粗 | TG:`ui/ActionBar/Theme.java:7797`、TG:`ui/ActionBar/Theme.java:7790` | 11sp（`labelSmall`） | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:110`、MD:`ui/theme/MaodouDesign.kt:126` | −2sp | 提到 13sp | 明显 |
| 未读徽章最小宽度 | 20.666dp（`BADGE_TEXT_MIN_WIDTH` 8dp + 2 × `BADGE_TEXT_PADDING` 6.333dp） | TG:`ui/Cells/DialogCell.java:1230`、TG:`ui/Cells/DialogCell.java:1231`、TG:`ui/Cells/DialogCell.java:1232` | M3 `Badge` 由内容自适应，仓库内无 minWidth 约束 | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:106` | 口径不同 | 保持自适应 | 结构差异 |
| 未读徽章右外边距 | 15.666dp（`BADGE_MARGIN`） | TG:`ui/Cells/DialogCell.java:1234`、TG:`ui/Cells/DialogCell.java:2517` | 由行 `padding(horizontal = 14.dp)` + `Badge` 自身内边距决定 | MD:`ui/screen/chatlist/ChatListComponents.kt:145`、MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:106` | ≈ | 保持 | 一致 |
| 置顶行背景 | 整行铺 `key_chats_pinnedOverlay`（覆盖色层，非独立卡片） | TG:`ui/Cells/DialogCell.java:4041` | 整行铺 `surfaceContainerLow` | MD:`ui/screen/chatlist/ChatListComponents.kt:133` | 均为整行底色，色系不同 | 保持（不抄色值） | 一致 |
| 置顶图标位置 | 行左侧：`pinLeft = dp(14)`，`pinTop = dp(43)` / `dp(39)` | TG:`ui/Cells/DialogCell.java:2495`、TG:`ui/Cells/DialogCell.java:2435`、TG:`ui/Cells/DialogCell.java:2458` | 标题行右侧（标题之后、时间之前），13dp、旋转 40° | MD:`ui/screen/chatlist/ChatListComponents.kt:186`、MD:`ui/screen/chatlist/ChatListComponents.kt:189` | 左右相反 | 移到行左侧，14dp | 需调整 |
| 置顶图标尺寸 | 由 `dialogs_pinnedDrawable` 内在尺寸决定（未定位） | TG:`ui/Cells/DialogCell.java:2493` | 13dp | MD:`ui/screen/chatlist/ChatListComponents.kt:189` | 未定位 | 核对 TG 图标内在尺寸后对齐 | 未定位 |
| 左滑触发阈值 | 行宽的 45%（`getSwipeThreshold` 返回 `0.45f`） | TG:`ui/DialogsActivity.java:2682` | 动作宽的 45%（`actionWidthPx * 0.45f`，动作宽固定 76dp） | MD:`ui/component/SwipeableChatItem.kt:88`、MD:`ui/component/SwipeableChatItem.kt:83` | 基准不同（行宽 vs 76dp 固定值） | 改为行宽比例 0.45 | 需调整 |
| 左滑逃逸速度 | 3500（`getSwipeEscapeVelocity`） | TG:`ui/DialogsActivity.java:2687` | 无速度阈值（仅位移阈值） | MD:`ui/component/SwipeableChatItem.kt:88` | 缺 | 补速度阈值 | 未对齐 |
| 左滑速度阈值 | `Float.MAX_VALUE`（禁用 ItemTouchHelper 默认速度判定） | TG:`ui/DialogsActivity.java:2691` | 无对应实现 | MD:`ui/component/SwipeableChatItem.kt:88` | — | 与「补速度阈值」同批处理 | 未对齐 |
| 左滑操作集 | 单动作、6 选 1：置顶 / 标记已读 / 归档 / 免打扰 / 删除 / 文件夹 | TG:`ui/Components/SwipeGestureSettingsView.java:28`–TG:`ui/Components/SwipeGestureSettingsView.java:33` | 右滑露出「置顶 + 已读」，左滑露出「免打扰 + 归档 + 删除」，共 5 动作、双向 | MD:`ui/component/SwipeableChatItem.kt:193`–MD:`ui/component/SwipeableChatItem.kt:228`（左滑三动作）、MD:`ui/component/SwipeableChatItem.kt:231`–MD:`ui/component/SwipeableChatItem.kt:258`（右滑两动作） | 集合与方向都不同 | 见表 3「滑动动作可配置」 | 结构差异 |
| 滑动动作块宽度 | 未定位（TG 动作块宽度随 `SwipeGestureSettingsView` 绘制，无单一常量） | — | 76dp | MD:`ui/component/SwipeableChatItem.kt:83` | 未定位 | 先固定 76dp，TG 侧待补 | 未定位 |
| 长按菜单项清单 | 置顶/取消置顶 → 免打扰/取消免打扰 → 删除（共 3 项；另有文件夹列表） | TG:`ui/DialogsActivity.java:8711`、TG:`ui/DialogsActivity.java:8772`、TG:`ui/DialogsActivity.java:8793` | 多选 → 全部已读 → 置顶 → 免打扰 → 密聊 → 静音至 → 归档 → 标记已读 → 清草稿 → 清本地记录 → 共享媒体 → 复制名称 → 复制 ID → 查看资料 → 查看收藏 → 文件夹 → 删除（共 17 项） | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:65`–MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:168` | MD 多 14 项 | 见表 3；MD 项保留为超集 | 结构差异 |
| 长按菜单项最小宽度 | 160dp（`setMinimumWidth(160)`） | TG:`ui/DialogsActivity.java:8717`、TG:`ui/DialogsActivity.java:8778`、TG:`ui/DialogsActivity.java:8798` | M3 `DropdownMenuItem` 默认（仓库内未声明） | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:65` | 未定位 | 对齐 160dp 最小宽 | 未定位 |
| 底部浮动按钮尺寸 | 48×48dp | TG:`ui/Components/FragmentFloatingButton.java:181` | M3 `FloatingActionButton` 规范 56dp（仓库内未显式声明） | MD:`ui/screen/chatlist/ChatListFab.kt:50` | +8dp | 显式设 48dp | 需调整 |
| 浮动按钮右边距 / 下边距 | 右 20dp、下 14dp | TG:`ui/Components/FragmentFloatingButton.java:184` | 外层仅 `navigationBarsPadding()` + `PinnedBottomNavMetrics.BarHeight`，未固定 20/14 | MD:`ui/screen/chatlist/ChatListFab.kt:47`、MD:`ui/screen/chatlist/ChatListFab.kt:48` | 未定位确切值 | 显式设右 20dp / 下 14dp | 未定位 |
| 列表末项与底部留白 | 列表底部内边距由 `RecyclerListView` 计算，仓库内无单一常量 | — | 84dp（常态）/ 112dp（多选态）/ `FloatingBottomBarContentPadding`（悬浮底栏态） | MD:`ui/screen/chatlist/ChatListContent.kt:307`–MD:`ui/screen/chatlist/ChatListContent.kt:312` | 未定位 TG 对照值 | 以「FAB 不遮挡末项」为准实测 | 未定位 |

### B. 聊天详情（`ui/screen/chatdetail/**`）

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 气泡最大宽度 | `min(父宽, 屏高) − 80dp`（即左右各留 40dp）；平板分档：`getMinTabletSide() − 80dp` | TG:`ui/Cells/ChatMessageCell.java:7401`、TG:`ui/Cells/ChatMessageCell.java:7399` | `屏宽 × 0.78`，上限 480dp | MD:`ui/component/TextMessageBubble.kt:113` | 口径不同（TG 取宽高较小值再减 80dp） | 改为 `min(w, h) − 80dp`，平板分档同 TG | 需调整 |
| 气泡圆角（默认主题） | `bubbleRadius` 默认 17dp，实际 `rad = dp(17 − 2) = 15dp` | TG:`messenger/SharedConfig.java:320`、TG:`ui/Cells/ChatMessageCell.java:11002`、TG:`ui/Cells/ChatMessageCell.java:11003` | 默认 18dp；TG 主题 14dp；圆角主题 22dp | MD:`ui/theme/ThemeStyle.kt:32`、MD:`ui/theme/ThemeStyle.kt:36`、MD:`ui/theme/ThemeStyle.kt:40` | 默认 +3dp | 默认改为 15dp | 需调整 |
| 气泡贴近角 | `nearRad = min(dp(3), rad)` | TG:`ui/Cells/ChatMessageCell.java:11007` | 尾角 4.5dp | MD:`ui/component/TextBubbleHelpers.kt:27` | +1.5dp | 收到 3dp | 轻微 |
| 气泡尾巴 / 尖角 | 无三角尾：改为「非组尾角切平 + 贴近角 3dp」，收件侧再切 `dp(6)` 斜边 | TG:`ui/Cells/ChatMessageCell.java:13418`、TG:`ui/Cells/ChatMessageCell.java:13419` | 组边缘收紧为 4.5dp 小圆角，无斜切边 | MD:`ui/component/TextBubbleHelpers.kt:27`、MD:`ui/component/TextBubbleHelpers.kt:29`–MD:`ui/component/TextBubbleHelpers.kt:40` | 语义相近，实现不同 | 见表 2「角尾替代三角尾」 | 结构差异 |
| 气泡内文字边距 | 无单一常量，随 `bubbleRadius` 派生：`≥15` 时 `+2dp`，`≥11` 时 `+1dp` | TG:`ui/Cells/ChatMessageCell.java:13736`–TG:`ui/Cells/ChatMessageCell.java:13740` | 水平 8dp、垂直 8dp | MD:`ui/component/TextMessageBubble.kt:188` | 口径不同 | 见表 2 | 未定位 |
| 气泡正文 | 16dp（`dp(SharedConfig.fontSize)`，`fontSize` 默认 16） | TG:`ui/ActionBar/Theme.java:8035`、TG:`messenger/SharedConfig.java:318` | 16sp（`bodyLarge`，行高 22sp） | MD:`ui/component/RichTextBubble.kt:65`、MD:`ui/theme/MaodouDesign.kt:121` | 一致 | 保持 | 一致 |
| 气泡内时间戳字号 | 12dp | TG:`ui/ActionBar/Theme.java:8408` | 11sp 行内 span | MD:`ui/component/RichTextBubble.kt:33` | −1sp | 提到 12sp | 轻微 |
| 气泡内时间戳位置 | 收件方 `timeX = 背景宽 − 9dp − 时间宽`；发件方 `= 布局宽 − 时间宽 − 38.5dp` | TG:`ui/Cells/ChatMessageCell.java:13806`、TG:`ui/Cells/ChatMessageCell.java:13804` | 正文末尾行内 span，前置两个空格 | MD:`ui/component/RichTextBubble.kt:31`–MD:`ui/component/RichTextBubble.kt:38` | 结构不同 | 见表 2「时间戳内联」 | 结构差异 |
| 输入栏高度 | 44dp（`DEFAULT_HEIGHT`） | TG:`ui/Components/ChatActivityEnterView.java:6471` | 输入框 `minHeight` 42dp | MD:`ui/screen/chatdetail/ChatDetailComposerInput.kt:69` | −2dp | 提到 44dp | 轻微 |
| 输入框圆角 | 未定位（`EditTextEx` 背景由 `Theme.createRoundRectDrawable` 派生，无单一常量） | — | 22dp | MD:`ui/screen/chatdetail/ChatDetailComposerInput.kt:70` | 未定位 | 先固定 22dp，TG 侧待补 | 未定位 |
| 输入框内边距 | 未定位 | — | 水平 14dp、垂直 10dp | MD:`ui/screen/chatdetail/ChatDetailComposerInput.kt:77` | 未定位 | 以实机视觉比对定 | 未定位 |
| 输入栏按钮容器尺寸 | 44×44dp（`DEFAULT_HEIGHT`） | TG:`ui/Components/ChatActivityEnterView.java:2755` | 40×40dp | MD:`ui/screen/chatdetail/ChatDetailComposerMainRow.kt:102`、MD:`ui/screen/chatdetail/ChatDetailComposerMainRow.kt:121` | −4dp | 提到 44dp | 需调整 |
| 输入栏图标尺寸 | 表情按钮内边距 7.5dp（44 − 2×7.5 ≈ 29dp 图标区），背景圆角 19dp | TG:`ui/Components/ChatActivityEnterView.java:2718`、TG:`ui/Components/ChatActivityEnterView.java:2721` | 22dp 图标 | MD:`ui/screen/chatdetail/ChatDetailComposerMainRow.kt:108`、MD:`ui/screen/chatdetail/ChatDetailComposerMainRow.kt:127` | −7dp | 图标提到 26dp | 需调整 |
| 输入栏按钮间距 | 未定位 | — | 2dp | MD:`ui/screen/chatdetail/ChatDetailComposerMainRow.kt:130` | 未定位 | 保持（已在代码注释中论证过） | 未定位 |
| 日期分隔条组件 | `ChatActionCell`（`isDateObject` 分支） | TG:`ui/ChatActivity.java:1886` | 自绘胶囊 | MD:`ui/screen/chatdetail/ChatDetailTimelineItems.kt:116`–MD:`ui/screen/chatdetail/ChatDetailTimelineItems.kt:138` | 实现不同 | 见下三行 | 结构差异 |
| 日期分隔条字号 | 14dp，加粗（`dp(max(16, fontSize) − 2)`） | TG:`ui/ActionBar/Theme.java:8414`、TG:`ui/ActionBar/Theme.java:8132` | 12sp（`labelMedium`，Medium 字重） | MD:`ui/screen/chatdetail/ChatDetailTimelineItems.kt:128`、MD:`ui/theme/MaodouDesign.kt:125` | −2sp | 提到 14sp 并加粗 | 明显 |
| 日期分隔条最大宽 | `min(宽 − 30dp, 272dp)` | TG:`ui/Cells/ChatActionCell.java:1811`、TG:`ui/Cells/ChatActionCell.java:1817` | 无限（仅 `padding(horizontal = 12.dp)`） | MD:`ui/screen/chatdetail/ChatDetailTimelineItems.kt:135` | 未限宽 | 加 272dp 上限 | 未对齐 |
| 日期分隔条内边距 | 文本顶偏移 `dp(7)` | TG:`ui/Cells/ChatActionCell.java:1900` | 水平 12dp、垂直 5dp | MD:`ui/screen/chatdetail/ChatDetailTimelineItems.kt:135` | 未定位 | 实机比对 | 未定位 |
| 长按消息操作面板项与顺序 | 回复 → 查看回复/主题 → 在主题中查看 → 置顶/取消置顶 → 翻译 → 编辑 → 举报 → 删除 | TG:`ui/ChatActivity.java:46000`、TG:`ui/ChatActivity.java:46005`、TG:`ui/ChatActivity.java:46015`、TG:`ui/ChatActivity.java:46019`、TG:`ui/ChatActivity.java:46024`、TG:`ui/ChatActivity.java:46029`、TG:`ui/ChatActivity.java:46044`、TG:`ui/ChatActivity.java:46069` | 表情条 → 选择 → 回复 → 复制类（复制/带发送者/带时间/纯文本/名片/分享/译文/转写/消息 ID）→ AI 类 → 管理类（前移/收藏/置顶/提醒/重试/已读详情/信息/编辑/撤回/举报/删除） | MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:84`–MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:148`、MD:`ui/screen/chatdetail/ChatDetailMessageAiActions.kt:64`、MD:`ui/screen/chatdetail/ChatDetailMessageCopyActions.kt:60`、MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:48` | 顺序不同、项集为超集 | 见表 3 | 结构差异 |
| 面板项高度 | 48dp（`itemHeight` 默认） | TG:`ui/ActionBar/ActionBarMenuSubItem.java:51`、TG:`ui/ActionBar/ActionBarMenuSubItem.java:127` | M3 `TextButton` 默认高度（仓库内未声明） | MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:88` | 未定位 | 显式设 48dp | 未定位 |
| 面板项文字字号 | 16sp | TG:`ui/ActionBar/ActionBarMenuSubItem.java:97` | M3 `TextButton` 默认 bodyLarge 16sp | MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:88`、MD:`ui/theme/MaodouDesign.kt:121` | 一致 | 保持 | 一致 |
| 面板项副标题字号 | 13sp | TG:`ui/ActionBar/ActionBarMenuSubItem.java:365` | 无副标题 | — | 缺 | 见表 3 | 未对齐 |
| 发送中状态图标 | 未定位（`ChatMessageCell` 内未找到单一尺寸常量） | — | 容器 14dp、进度圈 12dp、描边 1.5dp | MD:`ui/component/MessageStatusIcon.kt:56`、MD:`ui/component/MessageStatusIcon.kt:67`、MD:`ui/component/MessageStatusIcon.kt:68` | 未定位 TG 对照值 | 补 TG 侧取值后对齐 | 未定位 |
| 已读 / 失败状态图标 | 未定位 | — | 14dp 图标 | MD:`ui/component/MessageStatusIcon.kt:77` | 未定位 TG 对照值 | 同上 | 未定位 |
| 状态图标位置 | 气泡内右下（发件方时间右偏 38.5dp） | TG:`ui/Cells/ChatMessageCell.java:13804` | 气泡外、消息行底部独立行（独立 `Row`，图标 12dp） | MD:`ui/component/UnifiedBubbleChrome.kt:196`–MD:`ui/component/UnifiedBubbleChrome.kt:218` | 结构不同 | 见表 2「状态图标外置」 | 结构差异 |

### C. 设置一级页（`ui/screen/settings/**`）

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 分组标题字号 | 14sp，加粗 | TG:`ui/Cells/HeaderCell.java:94`、TG:`ui/Cells/HeaderCell.java:95` | 14sp，Medium 字重（`labelLarge`） | MD:`ui/screen/settings/SettingsChrome.kt:141`、MD:`ui/theme/MaodouDesign.kt:124` | 字号一致，字重不同 | 改 Bold | 轻微 |
| 分组标题容器高度 | 40dp（`height = 40`），`textView` 最小高 `dp(40 − topMargin)` | TG:`ui/Cells/HeaderCell.java:44`、TG:`ui/Cells/HeaderCell.java:98` | 无固定高，底部内边距 4dp | MD:`ui/screen/settings/SettingsChrome.kt:143`–MD:`ui/screen/settings/SettingsChrome.kt:146` | 无对照高度 | 加 40dp 容器 | 未对齐 |
| 分组标题左边距 | 20dp（`padding = 20`） | TG:`ui/Cells/HeaderCell.java:49` | 20dp（`screenHorizontal` 16dp + `xs` 4dp） | MD:`ui/screen/settings/SettingsChrome.kt:144`、MD:`ui/theme/MaodouDesign.kt:22`、MD:`ui/theme/MaodouDesign.kt:29` | 一致 | 保持 | 一致 |
| 分组标题上边距 | 7dp（`topMargin = 7`） | TG:`ui/Cells/HeaderCell.java:49` | 无独立上边距（间距由 `sectionGap` 承担） | MD:`ui/theme/MaodouDesign.kt:30` | 口径不同 | 见表 2 | 结构差异 |
| 设置行高（单行） | 50dp（`mini` 44dp；两行 60dp） | TG:`ui/SettingsActivity.java:1240` | `listRowMinHeight` 52dp | MD:`ui/theme/MaodouDesign.kt:72`、MD:`ui/screen/settings/SettingsChrome.kt:95` | +2dp | 收到 50dp | 轻微 |
| 设置行高（旧版 `TextCell`） | 50dp（`heightDp = 50`） | TG:`ui/Cells/TextCell.java:64`、TG:`ui/Cells/TextCell.java:186` | 同上 52dp | MD:`ui/theme/MaodouDesign.kt:72` | +2dp | 同上 | 轻微 |
| 行标题字号 | 16sp | TG:`ui/SettingsActivity.java:1180`、TG:`ui/Cells/TextCell.java:100` | 未定位：由外部库 `mochi-compose` 决定 | MD:`ui/component/mochi/MaodouMochiList.kt:157`（调用点）、MD:`app/build.gradle.kts:334`（依赖声明） | 未定位 | 在 `mochi-compose` 0.3.0 源码中定位后对齐 | 未定位 |
| 行副标题字号 | 13sp | TG:`ui/SettingsActivity.java:1184`、TG:`ui/Cells/TextCell.java:107` | 未定位（同一外部库） | MD:`app/build.gradle.kts:334` | 未定位 | 同上 | 未定位 |
| 行右侧值字号 | 16sp | TG:`ui/SettingsActivity.java:1188`、TG:`ui/Cells/TextCell.java:115` | 未定位（同一外部库） | MD:`app/build.gradle.kts:334` | 未定位 | 同上 | 未定位 |
| 行图标块尺寸 | 28×28dp | TG:`ui/SettingsActivity.java:1194` | `leadingTileSize` 32dp | MD:`ui/component/mochi/MaodouMochiList.kt:96`、MD:`ui/theme/MaodouDesign.kt:73` | +4dp | 收到 28dp | 需调整 |
| 行图标尺寸 | 24×24dp | TG:`ui/SettingsActivity.java:1174` | 18dp | MD:`ui/component/mochi/MaodouMochiList.kt:97` | −6dp | 提到 24dp | 明显 |
| 行内左边距 | 18dp（`mini` 9dp） | TG:`ui/SettingsActivity.java:1194` | 未定位（外部库默认） | MD:`ui/component/mochi/MaodouMochiList.kt:157` | 未定位 | 同上 | 未定位 |
| 行内右边距 | 20dp | TG:`ui/SettingsActivity.java:1195` | 未定位（外部库默认） | MD:`ui/component/mochi/MaodouMochiList.kt:157` | 未定位 | 同上 | 未定位 |
| 卡片圆角 | 无卡片（TG 设置为整行列表 + 分隔线） | TG:`ui/SettingsActivity.java:1240` | `MaodouListCard` 走外部库；仓库内仅有 `Radius.card = 16dp` token，未确认是否被设置页使用 | MD:`ui/theme/MaodouDesign.kt:43`、MD:`ui/screen/settings/SettingsScreen.kt:227` | 卡片圆角未定位 | 见表 2「卡片式设置」 | 未定位 |
| 开关行布局 | `SettingCell` 通用行：图标块 + 标题/副标题 + 值 | TG:`ui/SettingsActivity.java:1194`、TG:`ui/SettingsActivity.java:1184` | `MaodouListSwitchRow` → `MaodouListRow` + 开关 trailing | MD:`ui/screen/settings/SettingsSwitchRow.kt:27`、MD:`ui/component/mochi/MaodouMochiList.kt:191` | 结构一致，尺寸随图标块 | 随图标块一起对齐 | 结构差异 |

## 表 2：有意保留的差异（不改，但写清理由）

| 差异项 | Telegram 做法 | Maodouchat 做法 | 保留理由 | 依据 |
| --- | --- | --- | --- | --- |
| 密聊强调色 | 密聊用统一的绿色系强调 | 密聊用品牌主色 + 密聊标识文字 | 品牌识别；密聊在列表中必须一眼可辨 | MD:`ui/screen/chatlist/ChatListComponents.kt:176` |
| 品牌色体系 | Telegram 蓝 / 自定义主题 | 毛豆（Maodou）自有配色 + 三套主题族 | 品牌资产不可替换；本文档只记几何，不把 TG 色值当目标 | MD:`ui/theme/ThemeStyle.kt:29` |
| 无障碍加高 | TG 无障碍主要落在字号缩放（`SharedConfig.fontSize`） | Maodouchat 额外保证气泡前景对比度 ≥ WCAG AA | TG 的气泡前景对比在深色气泡下不达标；这是能力增强，不是几何回退 | MD:`ui/component/BubbleThemeTokens.kt:120` |
| 气泡内文字边距 | 无单一常量，随 `bubbleRadius` 派生 | 固定水平 8dp / 垂直 8dp | 固定值更好做行高预测与点击热区；派生式在小圆角主题下会塌陷 | MD:`ui/component/TextMessageBubble.kt:188`、TG:`ui/Cells/ChatMessageCell.java:13736` |
| 角尾替代三角尾 | 收件侧斜切边 + 贴近角 3dp | 组边缘收紧为 4.5dp 小圆角 | 三角尾在 Compose 圆角裁剪下需要自定义 Path，成本高于收益 | MD:`ui/component/TextBubbleHelpers.kt:27` |
| 气泡内时间戳 | 气泡内右下角独立绘制 | 正文末尾行内 span（11sp，两空格分隔） | 行内 span 随正文自然折行，避免长文本把时间挤出气泡 | MD:`ui/component/RichTextBubble.kt:31` |
| 消息状态图标位置 | 气泡内右下 | 气泡外、消息行底部独立行 | 状态图标外置后不会被长消息遮挡，也更易做无障碍朗读 | MD:`ui/component/UnifiedBubbleChrome.kt:196` |
| 副标题允许两行 | 副标题恒 1 行 | 副标题最多 2 行 | 群聊预览信息密度高；代价是行高不固定（表 1 已记） | MD:`ui/screen/chatlist/ChatListComponents.kt:222` |
| 卡片式设置页 | 整行列表 + 分隔线 | 分组卡片（`MaodouListCard`） | 毛豆设计语言的既定形态；Telegram 的分隔线列表在毛豆主题下层级感弱 | MD:`ui/screen/settings/SettingsScreen.kt:227` |
| 长按会话菜单 | 3 项（置顶 / 免打扰 / 删除） | 17 项超集（多选、归档、收藏、共享媒体、复制 ID…） | 我们的服务端能力比 TG 多（收藏、共享媒体、复制 ID 便于排障）；TG 的 3 项我们全覆盖 | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:65` |
| 双向滑动 | 左滑单动作（6 选 1） | 右滑=置顶+已读，左滑=免打扰+归档+删除 | 我们没有 TG 的「滑动动作全局配置」入口，双向直接暴露高频动作；用户更少设置步骤 | MD:`ui/component/SwipeableChatItem.kt:193`、MD:`ui/component/SwipeableChatItem.kt:231` |
| Telegram 独有功能（付费 / 频道 / 贴纸商店 / Passport） | 有完整入口与设置项 | 不做 | 自建服务端，无 Stars 结算、无 Passport KYC 体系、无官方贴纸商店 | 见表 3 |

## 表 3：未对齐功能清单（Telegram 有、我们没有；只列事实）

| 能力 | Telegram 事实 | Telegram 源文件:行号 | Maodouchat 现状 |
| --- | --- | --- | --- |
| 滑动动作全局配置 | 设置里可从 6 个动作中选 1 个作为左滑动作 | TG:`ui/Components/SwipeGestureSettingsView.java:28`–TG:`ui/Components/SwipeGestureSettingsView.java:33` | 已对齐（第 15 轮，见 15.3）：设置 → 通用 → 左滑动作，6 选 1；另保留 MD 的「默认三项」 |
| 聊天列表三行模式 | 可切到三行布局（行高 76dp，全局设置） | TG:`ui/Cells/DialogCell.java:1058`、TG:`ui/ThemeActivity.java:2388` | 不适用（第 15 轮，见 15.2）：MD 副标题本就最多 2 行、行高自然 74dp，已是三行密度 |
| 长按会话的「文件夹」动作 | 长按菜单可把会话移入自定义文件夹 | TG:`ui/DialogsActivity.java:8517` | 长按菜单有「文件夹管理」，但不是 TG 的文件夹（chat folder）体系 |
| 消息「在主题中查看」 | 长按消息可跳到该消息所属话题 | TG:`ui/ChatActivity.java:46015`（同分支 `ViewInTopic`） | 无 |
| 消息「查看回复 / 查看讨论串」 | 群聊内可进入话题串 | TG:`ui/ChatActivity.java:46005` | 无 |
| 消息「翻译」内置 | 长按消息可翻译 | TG:`ui/ChatActivity.java:46024` | 有 AI 翻译入口，但不在长按菜单的固定位次上（MD:`ui/screen/chatdetail/ChatDetailMessageAiActions.kt:64`） |
| 消息「举报」 | 长按消息可举报 | TG:`ui/ChatActivity.java:46044` | 有（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:147`），但不在 TG 的固定位次 |
| 面板项副标题 | 操作项支持 13sp 副标题 | TG:`ui/ActionBar/ActionBarMenuSubItem.java:365` | 无 |
| 消息已读详情（谁看过） | 长按消息可看已读成员列表 | TG:`ui/ChatActivity.java:31641` | 有（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:110`） |
| 表情回应（消息级 reaction） | 消息可加表情回应并显示汇总 | TG:`ui/ChatActivity.java:31872` | 有（MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:83`） |
| 消息撤回时限提示 | 撤回项附带剩余分钟数 | TG:`ui/ChatActivity.java:46069`（分支 `Remove`） | 有（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:138`） |
| 付费 / Stars | 消息可标价、群组订阅、Stars 余额、Stars 余额 | TG:`ui/ChatActivity.java:45956` | 无 |
| 频道 / 广播 | 频道订阅、发布者身份、频道内管理 | TG:`ui/DialogsActivity.java:5240` | 部分（MD 有 `chat_create_channel` 入口，MD:`ui/screen/chatlist/ChatListFab.kt:78`），频道语义（订阅/发布）未对齐 |
| 贴纸商店 / 贴纸包管理 | 内置贴纸商店、贴纸包编辑 | TG:`ui/DialogsActivity.java:5189` | 只有表情面板，无商店 |
| Telegram Passport | KYC 身份认证 | — （Passport 为独立 WebApp 模块） | 无 |
| 故事（Stories） | 会话列表顶部故事条、故事录制 | TG:`ui/DialogsActivity.java:5166`、TG:`ui/DialogsActivity.java:5189` | 无 |
| 消息搜索面板 | 聊天内搜索面板 + 过滤标签 | TG:`ui/DialogsActivity.java:8294` | 有独立搜索页，非面板 |
| 消息线程回复计数徽章 | 消息旁显示回复数 | TG:`ui/ChatActivity.java:46005` | 无 |

## 抽取覆盖的 Telegram 源文件清单

全部位于 `reference/Telegram/TMessagesProj/src/main/java/org/telegram/`（只读引用，本轮未做任何修改）。

| 文件 | 抽取条目数 | 用到的行号 |
| --- | --- | --- |
| `ui/Cells/DialogCell.java` | 22 | 170, 171, 172, 173, 700, 999, 1230, 1231, 1232, 1234, 1252, 1254, 2270, 2431, 2433, 2435, 2436, 2449, 2458, 2493, 2495, 2517, 4041, 4574 |
| `ui/ActionBar/Theme.java` | 9 | 7790, 7797, 7812, 7897, 8035, 8132, 8408, 8414 |
| `ui/DialogsActivity.java` | 9 | 5166, 5189, 5240, 8294, 8711, 8717, 8772, 8778, 8793, 8798, 8803, 2682, 2687, 2691 |
| `ui/Cells/ChatMessageCell.java` | 13 | 7399, 7401, 11002, 11003, 11007, 13418, 13419, 13736–13740, 13804, 13806 |
| `ui/ChatActivity.java` | 12 | 1886, 31641, 31872, 45956, 46000, 46005, 46015, 46019, 46024, 46029, 46044, 46069 |
| `ui/SettingsActivity.java` | 6 | 1174, 1180, 1184, 1188, 1194, 1240 |
| `ui/Cells/HeaderCell.java` | 5 | 44, 49, 94, 95, 98 |
| `ui/Cells/TextCell.java` | 4 | 64, 100, 107, 115, 186 |
| `ui/Components/ChatActivityEnterView.java` | 4 | 2718, 2721, 2755, 6471 |
| `ui/ActionBar/ActionBarMenuSubItem.java` | 3 | 51, 97, 127, 365 |
| `ui/Cells/ChatActionCell.java` | 3 | 1811, 1817, 1900 |
| `ui/Components/FragmentFloatingButton.java` | 2 | 181, 184 |
| `ui/Components/SwipeGestureSettingsView.java` | 1 | 28–33 |
| `messenger/SharedConfig.java` | 2 | 318, 320 |

合计 **14 个 Telegram 源文件**、**95 条带行号的取值**。

## Maodouchat 侧「数值未定位」项清单

| 界面元素 | 原因 | 建议定位方式 |
| --- | --- | --- |
| 设置页行标题 / 副标题 / 值字号、行内左右边距、卡片圆角 | 行组件由外部依赖 `io.github.feice11:mochi-compose:0.3.0` 提供，仓库内无源码（`app/build.gradle.kts:334`） | 打开 mochi-compose 0.3.0 源码，定位 `MochiListRow` / `MochiListCard` 的默认 `TextStyle` 与 `Shape` |
| 长按会话菜单项高度 / 最小宽度 | M3 `DropdownMenuItem` 默认值未在仓库内声明 | 显式给 `DropdownMenuItem` 设置 `Modifier.height(48.dp)` 与 `Modifier.widthIn(min = 160.dp)` |
| 未读徽章最小宽度 / 圆角 | M3 `Badge` 默认值未在仓库内声明 | 显式给 `Badge` 设置 `Modifier.widthIn(min = 20.666.dp)` 与胶囊 shape |
| 浮动按钮尺寸（56dp） | M3 `FloatingActionButton` 默认值未在仓库内声明 | 显式给 `FloatingActionButton` 设置 `Modifier.size(48.dp)` |
| 长按消息面板项高度（48dp） | M3 `TextButton` 默认值未在仓库内声明 | 显式给 `TextButton` 设置 `Modifier.height(48.dp)` |
| 会话行高（双行副标题 85dp） | 由 `titleMedium`/`bodyMedium` 的 `lineHeight` 推导，仓库内无常量 | 在 `ChatListItem` 显式约束行高，或改为单行副标题 |

## Telegram 侧「数值未定位」项清单

| 界面元素 | 原因 |
| --- | --- |
| 输入框圆角与内边距 | `ChatActivityEnterView` 的 `EditTextEx` 背景圆角由 `Theme.createRoundRectDrawable` 派生，仓库内无单一常量 |
| 发送按钮（`SendButton`）尺寸 | `SendButton` 自绘，无统一尺寸常量 |
| 消息状态图标（发送中 / 已读 / 失败）尺寸 | `ChatMessageCell` 内未找到单一尺寸常量 |
| 气泡内文字到边缘的内边距 | 随 `bubbleRadius` 派生，非常量 |
| 聊天列表末项与底部留白 | 由 `RecyclerListView` 的 padding 计算，无单一常量 |
| 滑动动作块宽度 | 随 `SwipeGestureSettingsView` 绘制，无单一常量 |
| 设置行内左右边距（MD 侧对照） | `SettingCell` 传参为 `mini ? 9 : 18` 与固定 `20`，MD 侧未定位对应值 |

## 验证记录

- 变更范围：`git diff --stat origin/main...HEAD` 只含 `docs/telegram-parity.md`。
- 行数：表 1 = **69 行**（A 会话列表 29 + B 聊天详情 25 + C 设置一级页 15）；表 2 = **12 行**；表 3 = **18 行**。
- 抽取来源：Telegram **14 个源文件 / 95 条带行号取值**（清单见上）；Maodouchat 侧 **24 个源文件**。
- 行号全量校验：本文 **260 条 `文件:行号` 引用全部回读源文件**，258 条指向真实非空行，另 2 条为图例中的占位前缀（无行号）。
- 行号抽查：随机抽 10 行，逐条回读源文件确认指向的值与表格一致（记录见 PR 描述）。
- Lint：`markdownlint-cli2 docs/telegram-parity.md`（仓库不遵守 MD013 行宽，运行时以
  `--config <tmp>.markdownlint-cli2.jsonc` 关闭 MD013），**0 error(s)**。

## 下一轮（W25B）建议优先级

> 第 14 轮复核：下列 1–9 中除第 4 项外均已落地（见下一节）；第 4 项与 TG 源码冲突
> （默认布局的钉在时间戳左侧，不是行左侧），按 14.4 处理、不按本清单左移。
> 第 10 项 `mochi-compose` 的来源问题也已用「设置页调用点显式覆盖 28/24」绕过。
> 本清单保留为历史排期依据，不再作为待办。

按「对 Telegram 同等水平」的可见影响排序，供协调者排期；本轮只记录，不改代码。

1. 会话列表副标题 14sp → 16sp、标题 16sp → 17sp、时间戳 11sp → 12sp（表 1 A 组，3 处字号）。
2. 气泡最大宽度口径改为 `min(w, h) − 80dp`（当前 `屏宽 × 0.78` 在宽屏上气泡过宽、在窄屏上与 TG 不一致）。
3. 会话行高 72dp → 70dp、头像 52dp → 56dp、头像与文本间距 12dp → 16dp（列表密度与 TG 对齐）。
4. 置顶图标从标题行右侧移到行左侧 14dp（位置错位是列表里最刺眼的差异之一）。
5. 滑动触发阈值从「76dp 固定值」改为「行宽 45%」，并补速度阈值（TG:`ui/DialogsActivity.java:2682`、`:2687`）。
6. 未读徽章改胶囊形 + 13sp 文字（TG:`ui/Cells/DialogCell.java:4574`、TG:`ui/ActionBar/Theme.java:7797`）。
7. 日期分隔条 12sp → 14sp 并加粗、限宽 272dp（TG:`ui/Cells/ChatActionCell.java:1817`）。
8. 设置行图标 18dp → 24dp、图标块 32dp → 28dp（TG:`ui/SettingsActivity.java:1174`、`:1194`）。
9. 输入栏按钮容器 40dp → 44dp、图标 22dp → 26dp（TG:`ui/Components/ChatActivityEnterView.java:2755`）。
10. 定位 `mochi-compose` 0.3.0 内的设置行字号 / 卡片圆角，纳入下一轮对齐。

## 第 14 轮复核（2026-12-08）：A/B 已落地、3 处表/源码冲突

### 14.1 复核方法

- **TG 侧**：逐行回读 `reference/Telegram`。本版（v13.0.2）行号相对 W25A 抽取时已有 ±4 漂移，
  所以每次先确认「那一行现在是不是那个值」，再比对。
- **MD 侧**：读代码 + 设备实测。设备 `emulator-5556`（AVD `test` 的只读副本，Metal），
  1080×2424 / 420dpi，debug APK；`px ÷ 2.625 = dp`。
- **不按旧表的「建议」改**：三处冲突见 14.3–14.5。

### 14.2 已落地（实测现值，后续直接引用这一节）

| 组 | 元素 | 现值 | 落点 |
| --- | --- | --- | --- |
| A | 头像 | 56dp | `ui/screen/chatlist/ChatListComponents.kt` + `MaodouDesign.Size.chatListAvatar` |
| A | 头像左边距 / 头像与文本间距 | 11dp / 16dp | `MaodouDesign.Spacing.chatRowStart`、`chatAvatarGap` |
| A | 标题 / 副标题 / 时间戳 | 17sp / 16sp / 12sp | `ui/screen/chatlist/ChatListTypography.kt` |
| A | 未读徽章 | 13sp Bold + 胶囊（`clip(DesignShapes.full)`） | `ChatListTimeHelpers.kt`、`ChatListBadgeStyle` |
| A | 会话行高 | **74dp**（自然值 9 + 56 + 9，见 14.3） | `ChatListItemParityGeometryTest` 锚定 |
| A | 左滑阈值 / 逃逸速度 | 行宽 45% / 3500 px·s⁻¹ | `ui/component/SwipeableChatItem.kt` |
| A | 置顶钉尺寸 | **14dp**（本轮由 13dp 改，见 14.4） | `MaodouDesign.Size.chatListPinIcon` |
| B | 气泡最大宽 | `min(父宽, 屏高) − 80dp` | `ui/component/TextBubbleHelpers.kt` |
| B | 气泡圆角 / 贴近角 | 15dp / 3dp | `ui/theme/ThemeStyle.kt`、`bubbleShapeFor()` |
| B | 气泡内时间戳 | 12sp | `ui/component/RichTextBubble.kt` |
| B | 输入栏按钮 / 图标 | 44dp / 26dp | `MaodouDesign.Size.composerButton` / `composerIcon` |
| B | 输入框高度 | 自然 44dp（24dp 行高 + 上下各 10dp）；下限本轮钉到 44dp | `ChatDetailComposerInput.kt` |
| B | 日期分隔条 | 14sp Bold、最大宽 272dp | `ChatDetailDateSeparator.kt`、`Size.chatActionMaxWidth` |
| B | 长按面板项高 | 48dp | `ChatDetailMessageActionsSheet.kt` |
| C | 设置行高 | 50dp（设备实测 131px = 49.9dp） | `MaodouDesign.Size.listRowMinHeight` |
| C | 设置行图标块 / 图标 | 28dp / 24dp（设备实测 74×73px = 28.2×27.8dp） | `SettingsScreenRows.kt` 调用点显式覆盖 |

### 14.3 冲突一：行高「70dp」和头像「56dp」是两套 TG 布局，不能同时成立

- TG 两行布局：`heightDefault = 70`（`ui/Cells/DialogCell.java:175`），头像 **52×52**、`avatarTop = dp(9)`
  （`:2518`、`:2536`）→ 9 + 52 + 9 = 70。
- TG 三行布局：`heightThreeLines = 76`（`:176`），头像 **56×56**、`avatarTop = dp(11)`（`:2495`、`:2513`）
  → 11 + 56 + 9 = 76。
- 旧表把「70dp 行高」与「56dp 头像」并列，数学上不成立（70 < 9 + 56 + 9）。
- MD 现在 56dp 头像 + 上下 9dp = **74dp**，是 56dp 头像的自然值（表 2 已保留「副标题最多两行」的
  三行布局取舍）。本轮不把行高改 70（要退回 52 头像），也不硬补 2dp 到 76。

### 14.4 冲突二：置顶钉「行左侧 14dp」是拖拽/三行布局，默认布局在时间戳左侧

- `pinLeft = 宽 − 图标宽 − dp(14)` 是 `DialogCell.java:2556-2560` 的拖拽排序绘制点；RTL 才取 `dp(14)`。
- 默认两行布局的内联置顶钉画在时间带里：`canvas.translate(timeLeft, timeTop)` 之后
  `canvas.translate(dp(20), 0)`，再用 `dialogs_pinnedDrawable2` 画在时间戳左侧
  （`ui/Cells/DialogCell.java:4228-4258`）。
- MD 现在就是「标题行右端、时间戳左侧」，与 TG 默认布局一致，**位置不改**；
  只把尺寸从 13dp 改成 14dp：`msg_pin_mini` 的 mdpi 内在尺寸 14×14（hdpi 21 / xhdpi 28 / xxhdpi 42）。

### 14.5 冲突三：设置「分组标题」组件在 MD 没有调用点

- `SettingsSectionLabel`（`ui/screen/settings/SettingsChrome.kt`）与
  `SecuritySectionLabel`（`ui/screen/settings/AccountSecurityDisplayRows.kt`）全仓库 **0 调用**。
- 设置页实际用的是卡片分组（表 2「卡片式设置页」为有意差异），没有 TG 那种「列表外分组标题」。
- 因此表 1 C 组的三行（14sp 加粗 / 40dp 容器 / 7dp 上边距）在 MD 没有对应渲染，
  记「不适用（无分组标题）」，不按 HeaderCell 改字重。本轮曾按旧表改成 Bold，复核调用点后已回退。

### 14.6 本轮改动（两个 commit）

| 项 | 改前 | 改后 | 守卫 |
| --- | --- | --- | --- |
| 置顶钉尺寸 | 13dp（ink 28×30px @3x） | 14dp（ink 29×32px @3x） | `ChatListItemParityGeometryTest`「pinned icon … 14dp」；回退 13dp 时断言红 |
| 输入框最小高 | 42dp（`capsuleHeight`；自然高本来就是 44dp） | 44dp | `ChatComposerInputGeometryTest`：渲染高 44dp + token 44dp；回退 42dp 时 token 断言红 |

输入框这项目前**没有视觉差异**——自然高由 24dp 行高 + 上下各 10dp 得到，改的是失效下限，
防止字号/内边距被收紧时塌回 42dp。像素对照与尺寸证据见 `docs/screenshots/render-r14/`。

## 第 15 轮（2026-12-08）：表 2/3 的结构与交互差异

### 15.1 截图证据改为真实设备渲染（登录问题已解决）

- 设备 `emulator-5558`，1080×2424 / 420dpi（`px ÷ 2.625 = dp`），debug APK。
- 服务器：从模拟器访问 `10.0.0.145:8080` **不可达**（`Connection failed`），
  改用 AVD 的宿主别名 `http://10.0.2.2:8080` 后 `Test connection` 返回 `Connected. Server applied.`。
  账号 `alex@example.com` / `password123` 登录成功，进入会话列表。
- 设备实测（本轮新采）：会话行高 194px = **73.9dp**、头像 147px = **56.0dp**、
  头像左边缘 29px = **11.0dp** —— 与 14.2 的 74 / 56 / 11 一致。
- **限制**：全新设备没有已确认设备，E2EE 未就绪（提示 `Encryption isn't ready yet`），
  发出的消息停在失败态，长按失败气泡只弹 `Send failed` 对话框，打不开操作面板。
  因此长按面板仍用 Robolectric 固定宽渲染取证，设备截图只覆盖会话列表 / 聊天详情 / 设置页。

### 15.2 三行布局：TG 是全局用户设置，不是设备自适应；MD 不新增开关

- 开关：`SharedConfig.useThreeLinesLayout`，`ui/messenger/SharedConfig.java:343` 声明，
  `:639` 从 `mainconfig` 读取且**默认 `false`**，`:1197` 由 `setUseThreeLinesLayout` 写入并广播 `dialogsNeedReload`。
- 入口：设置 → 聊天设置 → 「Two lines / Three lines」选择器
  （`ui/ThemeActivity.java:2388-2393` 的 `ChatListCell.didSelectChatType`；文案 `res/values/strings.xml:2272-2273`）。
  **与平板、大屏、无障碍设置无关**，所有设备都有，默认两行。
- 三行布局的实际差异：`DialogCell.java:1058` 行高 76dp（`heightThreeLines`）、
  头像 56dp + `avatarTop=11`（`:2495`、`:2513`）、消息正文 `StaticLayout` 最多 2 行（`:2852-2856`）。
- MD 现状：头像 56dp、副标题 `maxLines = 2`（`ChatListComponents.kt:222`）、行高随内容自然增长到 74dp。
  也就是说 **TG「三行」的信息密度（标题 + 2 行预览）MD 一直都有**，差别只是 TG 固定 76dp 行高。
- 结论：**不新增开关**。加一个默认关闭的设置只换来 2dp 固定行高，
  却要引入「行高可切换」这条新的测试/布局维度（表 2 已把「副标题最多两行」记为有意差异）。

### 15.3 左滑动作可配置（已实现最小版：6 选 1）

- TG：`ui/Components/SwipeGestureSettingsView.java:28-33` 六个动作
  （置顶 / 标记已读 / 归档 / 免打扰 / 删除 / 文件夹），单动作、可在聊天设置里选一个；
  未设置且没有文件夹时默认「归档」（`SharedConfig.java:1567-1578`）。
- MD 新增：`util/ChatListSwipePreferences.kt`（按账号隔离的本地偏好，`ChatListLeftSwipeAction` 7 个值）。
- 设置入口：设置 → 通用 → 聊天外观组，`ChatListSwipeActionRow`。
  第一项 **默认三项** 是 MD 自己的既有行为（静音 / 归档 / 删除），其余 6 项与 TG 一一对应；
  保留默认项的 reason：直接改成单动作会让升级用户的高频动作从滑动上消失（表 2「双向滑动」仍成立）。
- 几何：单动作模式只露 **1 块 76dp**；开合阈值取 `min(整行 45%, 动作块 50%)`。
  TG 是「过 0.45 行宽即执行」，MD 是「露出后点击」，若沿用整行 45% 会出现阈值 > 露出宽度、
  永远打不开的死区，所以单动作模式把阈值收进块宽内；默认三动作模式口径不变。
  「删除」在单动作模式下保留滑到底直接执行（92% 块宽）。
- 「文件夹」动作接 MD 已有的 `chat_folder_manage` 对话框（移动会话到文件夹），不是新造概念。

### 15.4 面板项副标题（已实现）

- TG 能力：`ui/ActionBar/ActionBarMenuSubItem.java:365` 的 `subtextView` 固定 13sp；
  消息菜单里的真实用处是「自动删除倒计时」（`ui/ChatActivity.java:1097`）与欢迎语回退说明（`:33462`）。
- MD 原来的差异：面板项只有一行 `Text`，「撤回」把剩余分钟拼进标题
  （`chat_revoke_with_limit`，`ChatDetailMessageManageActions.kt:138`）。
- 本轮：新增 `MessageActionSheetItem`（主标题 + 可选副标题，副标题 = `typography.bodySmall` = 13sp），
  「撤回」改为标题 `撤回` + 副标题 `剩余 N 分钟`（`chat_revoke` / `chat_revoke_remaining`）。
  另一个撤回确认对话框仍用 `chat_revoke_with_limit`，字符串保留。

### 15.5 本轮改动与守卫

| 项 | 改前 | 改后 | 守卫 |
| --- | --- | --- | --- |
| 左滑动作 | 固定三动作 | 设置里 6 选 1（保留「默认三项」） | `SwipeableChatItemLeftSwipePolicyTest`（露出宽 76dp vs 228dp、阈值封顶）；`SwipeableChatItemSingleActionTest`（只露配置块、点击执行、静音块不存在） |
| 动作 id 持久化 | — | `default/pin/read/archive/mute/delete/folder` | `ChatListLeftSwipeActionTest`（6 项顺序、id 往返、未知值回落 default） |
| 面板副标题 | 标题内联「（剩余 N 分钟）」 | 13sp 独立副标题 | `MessageActionSheetItemTest`（副标题可见，带副标题行高比无副标题行高 ≥ 14dp） |

本轮不动 `server/`、`ai/agent/`、`domain/messaging/Agent*`；未新增数据库字段。

设备复验（同一台 5558，装本轮 debug APK）：

- 设置 → 通用 → 左滑动作：默认选中「Default three」，选「Archive」后立即变深色选中态，
  回列表左滑只露一个 200px ≈ 76dp 的 Archive 块（`04-swipe-left-single-archive.png`）。
- 切回「Default three」后左滑仍露出 Mute / Archive / Delete 三块，各 200px
  （`05-swipe-left-default-three.png`）；默认模式下整条滑到底会直接删除，与改前一致。
- 截图目录：`docs/screenshots/render-r15/`（01 会话列表、02/03 设置项、04/05 两种滑动模式）。
