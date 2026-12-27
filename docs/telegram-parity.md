# Telegram 可量化规格对照与差距报告（W25A）

> 本轮只做「抽取 + 出差距报告」，**未修改任何生产代码**，**未运行 Gradle**，**未使用模拟器**。
> 基线：`origin/main` @ `84a371bb4`，分支 `docs/telegram-parity-report`。
> Telegram 参考源码：`reference/Telegram`（Telegram Messenger for Android，只读）。参考路径前缀统一记作 `reference/Telegram/TMessagesProj/src/main/java/org/telegram/`（下表简写为 `TG:`），Maodouchat 路径前缀统一记作 `app/src/main/java/com/maodouchat/`（下表简写为 `MD:`；少数例外如 `MD:app/build.gradle.kts:334` 为仓库根相对路径）。
>
> **参考源码的位置（第 21 轮澄清）**：`reference/Telegram` **不在 worktree 里**，它在
> `/Users/xalor/Documents/Maodouchat/reference/Telegram/`；worktree 内的 `git status` 永远是干净的，
> 找不到目录不代表参考源码不存在。回读时直接用绝对路径，**不复制、不提交**。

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
| 会话行高（单行副标题） | 70dp（`heightDefault`，头像 52dp + `avatarTop` 9dp×2，两行布局） | TG:`ui/Cells/DialogCell.java:175`、TG:`ui/Cells/DialogCell.java:1058` | **74dp**（头像 56dp + `contentRowInset` 9dp×2），随内容自然高，非固定值 | MD:`ui/screen/chatlist/ChatListComponents.kt:144`、MD:`ui/theme/MaodouDesign.kt:274` | +4dp | 保持（56dp 头像的自然值，见 14.3） | 轻微 |
| 会话行高（双行副标题） | 无对应模式（TG 副标题恒为 1 行） | TG:`ui/Cells/DialogCell.java:172` | 85dp（标题 22sp + 间隔 3dp + 副标题 2×20sp + 内边距 20dp） | MD:`ui/screen/chatlist/ChatListComponents.kt:222`、MD:`ui/screen/chatlist/ChatListComponents.kt:203` | 结构不同 | 见表 2「副标题允许两行」 | 结构差异 |
| 会话行高（TG 三行模式） | 76dp（`heightThreeLines`，`SharedConfig.useThreeLinesLayout` 时启用；头像 56dp + `avatarTop` 11dp + 9dp） | TG:`ui/Cells/DialogCell.java:176`、TG:`ui/Cells/DialogCell.java:1058` | 无三行模式开关；副标题 `maxLines = 2` 的 74dp 自然高已覆盖同等信息密度 | MD:`ui/screen/chatlist/ChatListComponents.kt:222` | 缺开关，差 2dp | 不加开关（15.2） | 结构差异 |
| 头像尺寸 | 56×56dp（三行布局 `:2513`；两行布局是 52×52 `:2536`） | TG:`ui/Cells/DialogCell.java:2513`、TG:`ui/Cells/DialogCell.java:2536` | 56dp（`AvatarSize.CHAT_LIST`） | MD:`ui/component/Avatar.kt:50`、MD:`ui/screen/chatlist/ChatListComponents.kt:159` | 一致 | 保持 | 一致 |
| 头像圆角 | `setRoundRadius(dp(26))`（近圆形） | TG:`ui/Cells/DialogCell.java:759` | `CircleShape` 圆形 | MD:`ui/component/Avatar.kt:89` | 形状一致，值不同 | 保持圆形 | 一致 |
| 头像左边距 | 11dp（`avatarStart`） | TG:`ui/Cells/DialogCell.java:173` | 11dp（`Spacing.chatRowStart`） | MD:`ui/screen/chatlist/ChatListComponents.kt:144`、MD:`ui/theme/MaodouDesign.kt:54` | 一致 | 保持 | 一致 |
| 头像与文本列间距 | 16dp（`messagePaddingStart` 72dp − 头像 56dp） | TG:`ui/Cells/DialogCell.java:174`、TG:`ui/Cells/DialogCell.java:2513` | 16dp（`Spacing.chatAvatarGap`） | MD:`ui/screen/chatlist/ChatListComponents.kt:162`、MD:`ui/theme/MaodouDesign.kt:58` | 一致 | 保持 | 一致 |
| 标题字号 | 17dp，加粗 | TG:`ui/Cells/DialogCell.java:1311` | 17sp SemiBold（`ChatListTitleStyle`） | MD:`ui/screen/chatlist/ChatListTypography.kt:19`、MD:`ui/screen/chatlist/ChatListComponents.kt:167` | 一致 | 保持 | 一致 |
| 副标题字号 | 16dp | TG:`ui/Cells/DialogCell.java:1313` | 16sp（`ChatListSubtitleStyle`） | MD:`ui/screen/chatlist/ChatListTypography.kt:16`、MD:`ui/screen/chatlist/ChatListComponents.kt:218` | 一致 | 保持 | 一致 |
| 时间戳字号 | 12dp | TG:`ui/ActionBar/Theme.java:7622` | 12sp（`ChatListTimeStyle`） | MD:`ui/screen/chatlist/ChatListTypography.kt:22`、MD:`ui/screen/chatlist/ChatListComponents.kt:193` | 一致 | 保持 | 一致 |
| 时间戳位置 | 右上角：`timeTop = dp(13)`，右边距 `dp(15)` | TG:`ui/Cells/DialogCell.java:2497`、TG:`ui/Cells/DialogCell.java:2332` | 与标题同行右对齐（标题与时间之间 `Spacer(6.dp)`） | MD:`ui/screen/chatlist/ChatListComponents.kt:193`、MD:`ui/screen/chatlist/ChatListComponents.kt:195` | 垂直位置未定（MD 无独立 timeTop） | 对齐 13dp 顶部偏移 | 轻微 |
| 未读徽章形状 | 全圆角胶囊：`drawRoundRect(rect, rect.height()/2f, ...)` | TG:`ui/Cells/DialogCell.java:4644` | `Modifier.clip(DesignShapes.full)`（`RoundedCornerShape(percent = 50)`） | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:113` | 一致 | 保持 | 一致 |
| 未读徽章高度 | 20.666dp（`BADGE_SIZE`） | TG:`ui/Cells/DialogCell.java:1289` | M3 `Badge` 规范高度 20dp（仓库内未显式声明） | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:113` | ≈0.7dp | 保持 | 一致 |
| 未读徽章文字字号 | 13dp，加粗 | TG:`ui/ActionBar/Theme.java:7521`、TG:`ui/ActionBar/Theme.java:7514` | 13sp Bold（`ChatListBadgeStyle`） | MD:`ui/screen/chatlist/ChatListTypography.kt:25`、MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:118` | 一致 | 保持 | 一致 |
| 未读徽章最小宽度 | 20.666dp（`BADGE_TEXT_MIN_WIDTH` 8dp + 2 × `BADGE_TEXT_PADDING` 6.333dp） | TG:`ui/Cells/DialogCell.java:1289`、TG:`ui/Cells/DialogCell.java:1290`、TG:`ui/Cells/DialogCell.java:1291` | M3 `Badge` 由内容自适应，仓库内无 minWidth 约束 | MD:`ui/screen/chatlist/ChatListTimeHelpers.kt:113` | 口径不同 | 保持自适应 | 结构差异 |
| 未读徽章右外边距 | 15.666dp（`BADGE_MARGIN`） | TG:`ui/Cells/DialogCell.java:1293`、TG:`ui/Cells/DialogCell.java:2581` | 由行 `end = Spacing.chatRowEnd`（15dp）+ `Badge` 自身内边距决定 | MD:`ui/screen/chatlist/ChatListComponents.kt:144`、MD:`ui/theme/MaodouDesign.kt:56` | ≈ | 保持 | 一致 |
| 置顶行背景 | 整行铺 `key_chats_pinnedOverlay`（覆盖色层，非独立卡片） | TG:`ui/Cells/DialogCell.java:4106`–TG:`ui/Cells/DialogCell.java:4110` | 整行铺 `surfaceContainerLow` | MD:`ui/screen/chatlist/ChatListComponents.kt:133` | 均为整行底色，色系不同 | 保持（不抄色值） | 一致 |
| 置顶图标位置 | 默认两行布局画在时间带里（`canvas.translate(timeLeft, timeTop)` 后再 `translate(dp(20), 0)`，即时间戳左侧）；行左 `dp(14)` 只在拖拽排序/RTL 时用 | TG:`ui/Cells/DialogCell.java:4234`–TG:`ui/Cells/DialogCell.java:4242`、TG:`ui/Cells/DialogCell.java:2557`–TG:`ui/Cells/DialogCell.java:2559` | 标题行右端、时间戳左侧，旋转 40° | MD:`ui/screen/chatlist/ChatListComponents.kt:181`–MD:`ui/screen/chatlist/ChatListComponents.kt:189` | 位置一致 | 保持（见 14.4） | 一致 |
| 置顶图标尺寸 | `msg_pin_mini` 内在尺寸 14×14dp（mdpi 14 / hdpi 21 / xhdpi 28 / xxhdpi 42） | TG:`ui/Cells/DialogCell.java:4241`–TG:`ui/Cells/DialogCell.java:4242`（`dialogs_pinnedDrawable2` 绘制点） | 14dp（`Size.chatListPinIcon`） | MD:`ui/screen/chatlist/ChatListComponents.kt:187`、MD:`ui/theme/MaodouDesign.kt:263` | 一致 | 保持 | 一致 |
| 左滑触发阈值 | 行宽的 45%（`getSwipeThreshold` 返回 `0.45f`） | TG:`ui/DialogsActivity.java:2684` | 行宽 45%（`rowWidthPx * THRESHOLD_RATIO`）；单动作模式再封顶到动作块 50% | MD:`ui/component/SwipeableChatItem.kt:73`、MD:`ui/component/SwipeableChatItemLeftSwipe.kt:44` | 一致（默认模式）；单动作模式有意封顶（15.3） | 保持 | 一致 |
| 左滑逃逸速度 | 3500（`getSwipeEscapeVelocity`） | TG:`ui/DialogsActivity.java:2689` | 3500 px/s（`ESCAPE_VELOCITY`，`escapes()` 判定） | MD:`ui/component/SwipeableChatItem.kt:74`–MD:`ui/component/SwipeableChatItem.kt:76` | 一致 | 保持 | 一致 |
| 左滑速度阈值 | `Float.MAX_VALUE`（禁用 ItemTouchHelper 默认速度判定，速度完全交给 `getSwipeEscapeVelocity`） | TG:`ui/DialogsActivity.java:2693` | 未用 ItemTouchHelper，自管位移与速度，无「默认速度判定」可禁用 | MD:`ui/component/SwipeableChatItem.kt:73`–MD:`ui/component/SwipeableChatItem.kt:76` | 实现机制不同 | 保持 | 结构差异 |
| 左滑操作集 | 单动作、6 选 1：置顶 / 标记已读 / 归档 / 免打扰 / 删除 / 文件夹 | TG:`ui/Components/SwipeGestureSettingsView.java:30`–TG:`ui/Components/SwipeGestureSettingsView.java:35` | 右滑露出「置顶 + 已读」，左滑露出「免打扰 + 归档 + 删除」，共 5 动作、双向 | MD:`ui/component/SwipeableChatItem.kt:193`–MD:`ui/component/SwipeableChatItem.kt:228`（左滑三动作）、MD:`ui/component/SwipeableChatItem.kt:231`–MD:`ui/component/SwipeableChatItem.kt:258`（右滑两动作） | 集合与方向都不同 | 见表 3「滑动动作可配置」 | 结构差异 |
| 滑动动作块宽度 | 未定位（TG 动作块宽度随 `SwipeGestureSettingsView` 绘制，无单一常量） | — | 76dp | MD:`ui/component/SwipeableChatItem.kt:83` | 未定位 | 先固定 76dp，TG 侧待补 | 未定位 |
| 长按菜单项清单 | 文件夹 → 标记已读/未读 → 置顶/取消置顶 → 免打扰/取消免打扰 → 删除（共 5 项，第 16 轮回读的 addView 顺序） | TG:`ui/DialogsActivity.java:8660`、TG:`ui/DialogsActivity.java:8689`、TG:`ui/DialogsActivity.java:8809`、TG:`ui/DialogsActivity.java:8830`、TG:`ui/DialogsActivity.java:8844` | 文件夹 → 标记已读/未读 → 置顶 → 免打扰 → 静音至 → 多选 → 全部已读 → 密聊 → 归档 → 清草稿 → 清本地记录 → 共享媒体 → 复制名称 → 复制 ID → 查看资料 → 查看收藏 → 删除（共 17 项，第 16 轮重排） | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:81`–MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:187` | MD 多 12 项 | 保持超集；TG 的 4 个非破坏性项排最前，删除留末位（TG 也最后） | 结构差异 |
| 长按菜单项最小宽度 | 160dp（`setMinimumWidth(160)`，五个项都设） | TG:`ui/DialogsActivity.java:8656`、TG:`ui/DialogsActivity.java:8680`、TG:`ui/DialogsActivity.java:8758`、TG:`ui/DialogsActivity.java:8819`、TG:`ui/DialogsActivity.java:8839` | 160dp（`Modifier.widthIn(min = MaodouDesign.Size.chatListMenuMinWidth)`） | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:77`、MD:`ui/theme/MaodouDesign.kt:179` | 一致 | 保持 | 一致 |
| 底部浮动按钮尺寸 | 48×48dp | TG:`ui/Components/FragmentFloatingButton.java:220`–TG:`ui/Components/FragmentFloatingButton.java:224`（`createSubButtonLayoutParams` / `createDefaultLayoutParams` 都是 48×48） | 48dp（`Modifier.size(Size.minTouchTarget)`） | MD:`ui/screen/chatlist/ChatListFab.kt:64`、MD:`ui/theme/MaodouDesign.kt:170` | 一致 | 保持 | 一致 |
| 浮动按钮右边距 / 下边距 | 右 20dp、下 14dp | TG:`ui/Components/FragmentFloatingButton.java:220`–TG:`ui/Components/FragmentFloatingButton.java:229`（右 20 / 下 14） | 右 20dp / 下 14dp（`offset` 把 M3 Scaffold 的 16dp 改成 20/14） | MD:`ui/screen/chatlist/ChatListFab.kt:54`–MD:`ui/screen/chatlist/ChatListFab.kt:57`、MD:`ui/theme/MaodouDesign.kt:62`、MD:`ui/theme/MaodouDesign.kt:64` | 一致 | 保持 | 一致 |
| 列表末项与底部留白 | 列表底部内边距由 `RecyclerListView` 计算，仓库内无单一常量 | — | 84dp（常态）/ 112dp（多选态）/ `FloatingBottomBarContentPadding`（悬浮底栏态） | MD:`ui/screen/chatlist/ChatListContent.kt:307`–MD:`ui/screen/chatlist/ChatListContent.kt:312` | 未定位 TG 对照值 | 以「FAB 不遮挡末项」为准实测 | 未定位 |

### B. 聊天详情（`ui/screen/chatdetail/**`）

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 气泡最大宽度 | `min(父宽, 屏高) − 80dp`（即左右各留 40dp）；平板分档：`getMinTabletSide() − 80dp` | TG:`ui/Cells/ChatMessageCell.java:7401`、TG:`ui/Cells/ChatMessageCell.java:7399` | `屏宽 × 0.78`，上限 480dp | MD:`ui/component/TextMessageBubble.kt:113` | 口径不同（TG 取宽高较小值再减 80dp） | 改为 `min(w, h) − 80dp`，平板分档同 TG | 需调整 |
| 气泡圆角（默认主题） | `bubbleRadius` 默认 17dp，实际 `rad = dp(17 − 2) = 15dp` | TG:`messenger/SharedConfig.java:320`、TG:`ui/Cells/ChatMessageCell.java:11002`、TG:`ui/Cells/ChatMessageCell.java:11003` | 默认 18dp；TG 主题 14dp；圆角主题 22dp | MD:`ui/theme/ThemeStyle.kt:32`、MD:`ui/theme/ThemeStyle.kt:36`、MD:`ui/theme/ThemeStyle.kt:40` | 默认 +3dp | 默认改为 15dp | 需调整 |
| 气泡贴近角 | `nearRad = min(dp(3), rad)` | TG:`ui/Cells/ChatMessageCell.java:10275` | 3dp（`bubbleShapeFor` 的 `tight`） | MD:`ui/component/TextBubbleHelpers.kt:111` | 一致 | 保持 | 一致 |
| 气泡尾巴 / 尖角 | 无三角尾：无组尾侧 `minRad = dp(4)`，贴近角 `nearRad = min(dp(3), rad)`；**v13.0.2 没有「收件侧 dp(6) 斜边」**（旧引用的 `:13418-13419` 已漂到 `onceFire` 绘制） | TG:`ui/Cells/ChatMessageCell.java:10275`、TG:`ui/Cells/ChatMessageCell.java:10286`、TG:`ui/Cells/ChatMessageCell.java:10308`–TG:`ui/Cells/ChatMessageCell.java:10324` | 贴近角 3dp；组内相接角也收紧到 3dp（TG 是 4dp） | MD:`ui/component/TextBubbleHelpers.kt:102`–MD:`ui/component/TextBubbleHelpers.kt:126` | 组内角 −1dp | 见表 2「角尾替代三角尾」；不按旧表的 6dp 改 | 结构差异 |
| 气泡内文字边距 | 水平随 `bubbleRadius` 派生：基础 11dp（本人 / 对方组中）、17dp（对方组尾），`≥15` 时 `+2dp`、`≥11` 时 `+1dp`；垂直固定 `dp(8)` | TG:`ui/Cells/ChatMessageCell.java:13856`–TG:`ui/Cells/ChatMessageCell.java:13860`、TG:`ui/Cells/ChatMessageCell.java:12313`–TG:`ui/Cells/ChatMessageCell.java:12324`、TG:`ui/Cells/ChatMessageCell.java:13881` | 水平 13dp（本人 / 对方组中，11+2）、19dp（对方组尾，17+2）；垂直 8dp | MD:`ui/component/TextBubbleHelpers.kt:55`、MD:`ui/component/TextMessageBubble.kt:195` | 一致 | 保持 | 一致 |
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
| 面板项高度 | 48dp（`itemHeight = 48`，`onMeasure` 用 `EXACTLY dp(48)`；单行文字折行时才放 56dp） | TG:`ui/ActionBar/ActionBarMenuSubItem.java:61`、TG:`ui/ActionBar/ActionBarMenuSubItem.java:140`–TG:`ui/ActionBar/ActionBarMenuSubItem.java:143` | 48dp 下限（`MessageActionSheetRowModifier`）；Robolectric 实测自然高 52dp | MD:`ui/screen/chatdetail/ChatDetailMessageActionSheetItem.kt:22` | 下限一致；自然值 +4dp | 保持 48dp 下限（字号缩放留余量） | 轻微 |
| 面板项文字字号 | 16sp | TG:`ui/ActionBar/ActionBarMenuSubItem.java:110` | 16sp（`bodyLarge`） | MD:`ui/screen/chatdetail/ChatDetailMessageActionSheetItem.kt:44`、MD:`ui/theme/MaodouDesign.kt:121` | 一致 | 保持 | 一致 |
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
| 行图标块尺寸 | 28×28dp | TG:`ui/SettingsActivity.java:1325`（`addView(iconLayout, createLinear(28, 28, …, 18, 0, 0, 0))`）、TG:`ui/SettingsActivity.java:1307`（`iconView` 24×24） | `leadingTileSize` 32dp | MD:`ui/component/mochi/MaodouMochiList.kt:96`、MD:`ui/theme/MaodouDesign.kt:73` | +4dp | 收到 28dp | 需调整 |
| 行图标尺寸 | 24×24dp | TG:`ui/SettingsActivity.java:1174` | 18dp | MD:`ui/component/mochi/MaodouMochiList.kt:97` | −6dp | 提到 24dp | 明显 |
| 行内左边距 | 18dp（`mini` 9dp） | TG:`ui/SettingsActivity.java:1325`（`addView(iconLayout, createLinear(28, 28, …, 18, 0, 0, 0))`）、TG:`ui/SettingsActivity.java:1307`（`iconView` 24×24） | 未定位（外部库默认） | MD:`ui/component/mochi/MaodouMochiList.kt:157` | 未定位 | 同上 | 未定位 |
| 行内右边距 | 20dp | TG:`ui/SettingsActivity.java:1195` | 未定位（外部库默认） | MD:`ui/component/mochi/MaodouMochiList.kt:157` | 未定位 | 同上 | 未定位 |
| 卡片圆角 | 无卡片（TG 设置为整行列表 + 分隔线） | TG:`ui/SettingsActivity.java:1240` | `MaodouListCard` 走外部库；仓库内仅有 `Radius.card = 16dp` token，未确认是否被设置页使用 | MD:`ui/theme/MaodouDesign.kt:43`、MD:`ui/screen/settings/SettingsScreen.kt:227` | 卡片圆角未定位 | 见表 2「卡片式设置」 | 未定位 |
| 开关行布局 | `SettingCell` 通用行：图标块 + 标题/副标题 + 值 | TG:`ui/SettingsActivity.java:1325`（`addView(iconLayout, createLinear(28, 28, …, 18, 0, 0, 0))`）、TG:`ui/SettingsActivity.java:1307`（`iconView` 24×24）、TG:`ui/SettingsActivity.java:1184` | `MaodouListSwitchRow` → `MaodouListRow` + 开关 trailing | MD:`ui/screen/settings/SettingsSwitchRow.kt:27`、MD:`ui/component/mochi/MaodouMochiList.kt:191` | 结构一致，尺寸随图标块 | 随图标块一起对齐 | 结构差异 |

### D. 通话记录 + 通话页（`ui/screen/call/**`）

> 本组为第 17 轮新增。TG 侧全部按 `reference/Telegram` 当前 HEAD（`7606ec2c4`，v13.4.4）逐行回读；
> 文档正文原先写的 v13.0.2 已过期，本组一律以本机源码为准。MD 侧几何值来自
> `CallHistoryRowGeometryTest` / `CallScreenGeometryTest` 的 Robolectric 实测（`w411dp-h891dp-xxhdpi`，
> density 3.0，`px ÷ 3 = dp`）。

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 通话记录行高 | 56dp（`callCellStyle ? dp(56) : dp(60) + separator`） | TG:`ui/Cells/ProfileSearchCell.java:396` | 56dp（44dp 头像位 + 上下各 4dp） | MD:`ui/screen/call/CallHistoryRow.kt:65`–MD:`ui/screen/call/CallHistoryRow.kt:73`、MD:`ui/theme/MaodouDesign.kt:203` | 一致 | 保持 | 一致 |
| 通话记录头像 | 44×44dp，左 14、上 6（`originalAvatarRect`） | TG:`ui/Cells/ProfileSearchCell.java:751` | 44dp，左 14、上 6 | MD:`ui/screen/call/CallHistoryRow.kt:78`、MD:`ui/screen/call/CallHistoryRow.kt:69` | 一致 | 保持 | 一致 |
| 通话记录文本列起点 | 72dp（`nameLeft = dp(leftBaseline)`，`leftBaseline` 手机 72 / 平板 80） | TG:`ui/Cells/ProfileSearchCell.java:458`、TG:`messenger/AndroidUtilities.java:398` | 72dp（左 14 + 头像 44 + 间距 14） | MD:`ui/screen/call/CallHistoryRow.kt:97` | 一致（手机分档） | 保持 | 一致 |
| 通话记录回拨位 | 48×48dp，右 8dp（`createFrame(48, 48, RIGHT \| CENTER_VERTICAL, 8, 0, 8, 0)`） | TG:`ui/CallLogActivity.java:458` | 48dp 触摸位，右 8dp | MD:`ui/screen/call/CallHistoryRow.kt:152`–MD:`ui/screen/call/CallHistoryRow.kt:156` | 一致 | 保持 | 一致 |
| 通话记录回拨图标 | 24dp（`menu_call_create_2_24.xml` / `menu_videocall.xml`） | TG:`res/drawable/menu_call_create_2_24.xml:3`（资源路径相对 `TMessagesProj/src/main/`） | 24dp（`Size.callHistoryCallbackIcon`） | MD:`ui/screen/call/CallHistoryRow.kt:162`、MD:`ui/theme/MaodouDesign.kt:207` | 一致 | 保持 | 一致 |
| 通话记录标题字号 | 15dp（`callCellStyle` 分支），加粗 | TG:`ui/Cells/ProfileSearchCell.java:553` | 16sp Regular（`bodyLarge`） | MD:`ui/screen/call/CallHistoryRow.kt:112` | +1sp，字重不同 | 未定位字重目标，暂不动 | 轻微 |
| 通话记录副标题字号 | 13dp（`callCellStyle` 分支） | TG:`ui/Cells/ProfileSearchCell.java:726` | 13sp（`bodySmall`） | MD:`ui/screen/call/CallHistoryRow.kt:145` | 一致 | 保持 | 一致 |
| 通话记录过滤结构 | 无「全部/未接/已拨」chip；TG 用主 tab 的 Calls 入口 + 顶栏菜单隐藏该 tab | TG:`ui/CallLogActivity.java:733`、TG:`ui/CallLogActivity.java:760` | 三档 `FilterChip`（全部 / 未接 / 已拨） | MD:`ui/screen/call/CallHistoryScreen.kt:151`–MD:`ui/screen/call/CallHistoryScreen.kt:173` | 结构不同（MD 多出三档过滤） | 保留（无 TG 对应量值可对齐） | 结构差异 |
| 通话页对端头像 | 135×135dp，圆角 `dp(135)/2` | TG:`ui/VoIPFragment.java:1053`、TG:`ui/Components/voip/ImageWithWavesView.java:35`、TG:`ui/VoIPFragment.java:1020` | 135dp（`AvatarSize.CALL_PEER`） | MD:`ui/screen/call/CallContactHeader.kt:64`、MD:`ui/theme/MaodouDesign.kt:219` | 一致 | 保持 | 一致 |
| 通话中控制键 | 53.5dp（`ITEM_SIZE = 52` + 帧 1.5dp） | TG:`ui/Components/voip/VoIpSwitchLayout.java:256`、TG:`ui/Components/voip/VoIpSwitchLayout.java:57` | 53.5dp（`Size.callControlButton`） | MD:`ui/screen/call/CallScreenControls.kt:324`、MD:`ui/theme/MaodouDesign.kt:224` | 一致 | 保持 | 一致 |
| 通话挂断键 | 52dp（`new VoIPToggleButton(context, 52f)`） | TG:`ui/VoIPFragment.java:1065` | 52dp（`Size.callEndButton`） | MD:`ui/screen/call/CallScreenControls.kt:276`、MD:`ui/theme/MaodouDesign.kt:226` | 一致 | 保持 | 一致 |
| 来电接听 / 拒接键 | 60dp（`buttonWidth = dp(60)`） | TG:`ui/Components/voip/AcceptDeclineView.java:106` | 60dp（`Size.callAcceptDeclineButton`） | MD:`ui/screen/call/CallScreenControls.kt:125`、MD:`ui/theme/MaodouDesign.kt:228` | 一致 | 保持 | 一致 |
| 通话中控制键间距 | 未定位（`VoIPButtonsLayout` 按 `(width / childCount − childWidth) / 2` 均分，无固定间距常量） | TG:`ui/Components/voip/VoIPButtonsLayout.java:45` | 14dp（`Spacing.rowGutter`） | MD:`ui/screen/call/CallScreenControls.kt:169` | 未定位 | 保持（14dp 是 `4 × 53.5 + 3 × 14 = 256` 在 411dp 宽下的均分值） | 未定位 |
| 通话页姓名 | 28dp（`callingUserTitle.setTextSize(28)`） | TG:`ui/VoIPFragment.java:1023` | 17sp（`headlineSmall`） | MD:`ui/screen/call/CallContactHeader.kt:82` | −11sp | 未在铁律允许的「有明确 TG 依据」外改动，记表 3 待评估 | 明显 |
| 通话中状态行字号 | 15dp（状态文字与计时器都是 15dp） | TG:`ui/Components/voip/VoIPStatusTextView.java:54`、TG:`ui/Components/voip/VoIPTimerView.java:41` | 状态 16sp（`bodyLarge`），时长末段 30sp span | MD:`ui/screen/call/CallContactHeader.kt:114`、MD:`ui/screen/call/CallContactHeader.kt:102` | 状态 +1sp；时长 +15sp | 见表 2「时长放大」 | 结构差异 |
| 通话结束时长字号 | 未定位（结束态时长仍在 `VoIPTimerView`，同为 15dp，无独立放大分支） | TG:`ui/Components/voip/VoIPTimerView.java:41` | 18sp（`headlineMedium`） | MD:`ui/screen/call/CallContactHeader.kt:141` | 未定位 TG 对应值 | 保留（MD 自有的结束态强调） | 未定位 |
| 通话页结构 | 单对端全屏 + 视频画中画；群通话走 `GroupCallActivity` | TG:`ui/VoIPFragment.java:1147`、TG:`ui/GroupCallActivity.java:4250` | 同一 `CallScreen` 覆盖单聊与群网格 | MD:`ui/screen/call/CallScreen.kt:60`–MD:`ui/screen/call/CallScreen.kt:134` | 结构不同 | 见表 2 | 结构差异 |

### E. 联系人页（`ui/screen/contacts/**` 的 `ContactItem`）

> 本组为第 17 轮新增。TG 联系人页的 `UserCell` 同时受构造参数 `padding` 与
> `setCallCellStyle(58)` 影响；真正生效的是 `ContactsAdapter.java:562` 在默认时间排序下
> 覆盖的 `setAvatarPadding(7, 1)`，下表按这条路径取值。

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 联系人行高 | 56dp（`callCellStyle ? 56 : 58` + `needDivider`） | TG:`ui/Cells/UserCell.java:501` | 56dp（44dp 头像 + 上下各 6dp） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:56`、MD:`ui/theme/MaodouDesign.kt:213` | 一致 | 保持 | 一致 |
| 联系人头像 | 44×44dp，圆角 `dp(22)` | TG:`ui/Cells/UserCell.java:490` | 44dp，圆形 | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:58`、MD:`ui/theme/MaodouDesign.kt:213` | 一致 | 保持 | 一致 |
| 头像左边距 | 14dp（`7 + padding`，padding = 7） | TG:`ui/Cells/UserCell.java:490`、TG:`ui/Adapters/ContactsAdapter.java:562` | 14dp（`Spacing.rowGutter`） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:56` | 一致（行内） | 保持 | 一致 |
| 头像上边距 | 6dp | TG:`ui/Cells/UserCell.java:490` | 6dp（`Spacing.tight`） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:56` | 一致 | 保持 | 一致 |
| 文本列起点 | 72dp（`64 + padding + paddingText` = 64 + 7 + 1） | TG:`ui/Cells/UserCell.java:250` | 72dp（左 14 + 头像 44 + 间距 14） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:59` | 一致（行内） | 保持 | 一致 |
| 联系人姓名字号 | 15dp（`setCallCellStyle` 里 `nameTextView.setTextSize(15)`） | TG:`ui/Cells/UserCell.java:485` | 16sp Medium（`bodyLarge`） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:63` | +1sp | 未定位字重目标，暂不动 | 轻微 |
| 联系人副标题字号 | 13dp（同一分支的 `statusTextView.setTextSize(13)`） | TG:`ui/Cells/UserCell.java:487` | 12sp Medium（`labelMedium`） | MD:`ui/screen/contacts/ContactsCreateAndScroll.kt:76` | −1sp | 未定位字重目标，暂不动 | 轻微 |
| 联系人行容器 | 整行列表 + 分隔线（`setSections()` 的 12dp 内缩圆角） | TG:`ui/ContactsActivity.java:414`、TG:`ui/Components/RecyclerListView.java:3505` | 分组卡片（`Surface` + `Radius.card` + 16dp 外边距），卡片内行左缘因此整体右移 16dp | MD:`ui/screen/contacts/ContactsMainContent.kt:278`–MD:`ui/screen/contacts/ContactsMainContent.kt:293` | 行内几何一致，绝对左缘 +16dp | 见表 2「卡片式联系人列表」 | 结构差异 |
| 分组字母栏 | `LetterSectionCell`：22dp 粗体，段高 64dp（`setSections` 的 12dp 内缩） | TG:`ui/Cells/LetterSectionCell.java:34`、TG:`ui/Cells/LetterSectionCell.java:31` | 13sp SemiBold 字母条，`Spacing.md` 上内边距 + `tinyGap` 下内边距 | MD:`ui/screen/contacts/ContactsMainContent.kt:254`–MD:`ui/screen/contacts/ContactsMainContent.kt:266` | 字号 −9sp，高度无固定值 | 未在铁律允许的「低成本且高把握」内，记表 3 | 明显 |

### F. 设置二级页（`ui/screen/settings/**` 的通知 / 账号安全 / AI 隐私）

> 本组为第 19 轮新增，**第 22 轮重锚**。第 19–20 轮那批 50 / 57.33 / 62dp 数字来自
> `w411dp-h891dp-xxhdpi` + Robolectric 默认 LEGACY 图形模式，而 LEGACY 模式不做字体度量
> （`fontMetrics` 全 0、`measureText` 与字号无关），文本节点恒定退化成 35px 高。
> 从第 22 轮起，本组数值改用 `@GraphicsMode(NATIVE)` + 设备同密度 `420dpi`（density 2.625），
> 英文文案逐项复现设备 uiautomator 值；下表的「MD 当前值」已按此口径更新。
> TG 侧行高/开关/分组标题按 `reference/Telegram` 当前 HEAD 逐行回读；三个二级页的行清单用
> `NotificationsSettingsActivity.java`、`PrivacySettingsActivity.java`、
> `ProfileNotificationsActivity.java` 的 RecyclerListView 适配器确认（不抄颜色/字符串）。

| 界面元素 | Telegram 值 | Telegram 源文件:行号 | Maodouchat 当前值 | Maodouchat 源文件:行号 | 差多少 | 建议 | 判定 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 单行设置项行高（账号安全 `InfoRow`） | 50dp（`setMeasuredDimension(..., dp(50) + needDivider)`） | TG:`ui/Cells/TextSettingsCell.java:124` | 50dp（第 19 轮由 Mochi 默认 52dp 显式收口）；NATIVE/420dpi 实测 49.90dp；设备实测 131px = 49.90dp | MD:`ui/screen/settings/AccountSecurityDisplayRows.kt:234`–MD:`ui/screen/settings/AccountSecurityDisplayRows.kt:241` | 一致（设备 −0.10dp） | 第 23 轮设备复核完成（见 22.4） | 一致（设备实测） |
| 单行设置项行高（直接调用 `MaodouListRow`、无副标题） | 50dp | TG:`ui/Cells/TextSettingsCell.java:124` | 52.19dp（Mochi `RowMinHeight` 52dp；NATIVE/420dpi 实测 52.19） | MD:`ui/component/mochi/MaodouMochiList.kt:157`、MD:`app/build.gradle.kts:334` | +2.19dp | 不全局改：带 32dp 图标的行自然高 71.62dp，强制 50dp 会裁切；只在账号安全 `InfoRow` 收口 | 轻微 |
| 带副标题行高（TG 用 `TextCheckCell` 的 value 第二行承载） | 64dp（`valueTextView` VISIBLE，`MEASURE_SPEC.EXACTLY`） | TG:`ui/Cells/TextCheckCell.java:153` | 71.62dp（单行副标题）/ 91.81dp（双行副标题），title + subtitle 自然高 | MD:`ui/screen/settings/SettingsNotification.kt:168`–MD:`ui/screen/settings/SettingsNotification.kt:176`、MD:`ui/screen/settings/SettingsAiPrivacy.kt:186`–MD:`ui/screen/settings/SettingsAiPrivacy.kt:196` | +7.62 / +27.81dp | 保持自适应；TG 的 64dp 是硬压，强压会裁掉内容（第 22 轮修正「−6.67」旧结论） | 结构差异 |
| 带右侧开关行高 | 50dp（无 value）/ 64dp（有 value） | TG:`ui/Cells/TextCheckCell.java:57`、TG:`ui/Cells/TextCheckCell.java:153` | 71.62dp（单行副标题）/ 91.81dp（双行副标题） | MD:`ui/screen/settings/SettingsSwitchRow.kt:19`–MD:`ui/screen/settings/SettingsSwitchRow.kt:44`、MD:`ui/screen/settings/SettingsAiPrivacy.kt:186` | 高于 50–64dp 区间 | 保持；无 1:1 对应（旧值 57.33 是 LEGACY 退化值） | 结构差异 |
| 行首图标块 | 未定位：三个二级页的 cell 类型只有 Header / TextSettings / TextCheck / TextDetail / NotificationsCheck，均无行首 `iconLayout` | TG:`ui/NotificationsSettingsActivity.java:965`–TG:`ui/NotificationsSettingsActivity.java:980`、TG:`ui/PrivacySettingsActivity.java:1069`–TG:`ui/PrivacySettingsActivity.java:1085` | 32dp（`MaodouLeadingIconTile` 默认块） | MD:`ui/component/mochi/MaodouMochiList.kt:96`、MD:`ui/component/mochi/MaodouMochiList.kt:171` | TG 无对应值 | 保留毛豆图标语言；没有 TG 目标值不改 | 未定位 |
| 行首图标 | 未定位（同上，二级页无行首图标） | — | 18dp（`MaodouLeadingIconTile` 默认图标） | MD:`ui/component/mochi/MaodouMochiList.kt:97` | TG 无对应值 | 同上 | 未定位 |
| 开关尺寸 | 37×20dp（`createFrame(37, 20, ..., 22, 0, 22, 0)`） | TG:`ui/Cells/TextCheckCell.java:127` | 64×28dp（Mochi 开关实测） | MD:`ui/component/mochi/MaodouMochiList.kt:191`、MD:`ui/component/mochi/MaodouMochiControls.kt:213` | +27×+8dp | 不缩：统一 M3/Mochi 开关形态；缩到 37×20 会破坏触摸与视觉一致性 | 结构差异 |
| 分组标题容器高 | 40dp（`height = 40`，`topMargin = 7`，文字最小高 33dp） | TG:`ui/Cells/HeaderCell.java:45`、TG:`ui/Cells/HeaderCell.java:49`、TG:`ui/Cells/HeaderCell.java:99` | 标题文字 22dp + 到首行 10dp = 32dp | MD:`ui/component/mochi/MaodouMochiList.kt:52`–MD:`ui/component/mochi/MaodouMochiList.kt:68`（`MaodouListSection` 包装）、MD:`ui/screen/settings/SettingsAccountSecurityScreen.kt:141`–MD:`ui/screen/settings/SettingsAccountSecurityScreen.kt:144` | −8dp | 外部库 header 未暴露高度参数，记表 2 | 轻微 |
| 分组标题左边距 | 20dp（`padding = 20`） | TG:`ui/Cells/HeaderCell.java:49`、TG:`ui/Cells/HeaderCell.java:102` | 32dp（卡片外 16dp + section 标题内 16dp） | MD:`ui/screen/settings/SettingsAccountSecurityScreen.kt:143`、MD:`ui/theme/MaodouDesign.kt:50`、MD:`ui/component/mochi/MaodouMochiList.kt:52` | +12dp | 卡片式分组的必然偏移，记表 2 | 结构差异 |
| 页面左右外边距（行文字左缘） | 21dp（`TextSettingsCell` 默认 padding = 21） | TG:`ui/Cells/TextSettingsCell.java:70`、TG:`ui/Cells/TextSettingsCell.java:90` | 32dp（卡片 16dp + 行内 16dp）；行内单独实测 16dp | MD:`ui/screen/settings/SettingsNotification.kt:160`–MD:`ui/screen/settings/SettingsNotification.kt:162`、MD:`ui/theme/MaodouDesign.kt:50`、MD:`ui/component/mochi/MaodouMochiList.kt:157` | +11dp | 卡片式保留，记表 2 | 结构差异 |

本轮落地只有一条：账号安全页的 `InfoRow` 从 Mochi 默认 52dp 收到 50dp（TG `TextSettingsCell`），
并在 `SettingsSecondaryRowGeometryTest` 里加了几何守卫；其余差异要么是外部库的卡片/分组样式，
要么 TG 侧根本没有对应值，按上表保留。

## 表 2：有意保留的差异（不改，但写清理由）

| 差异项 | Telegram 做法 | Maodouchat 做法 | 保留理由 | 依据 |
| --- | --- | --- | --- | --- |
| 密聊强调色 | 密聊用统一的绿色系强调 | 密聊用品牌主色 + 密聊标识文字 | 品牌识别；密聊在列表中必须一眼可辨 | MD:`ui/screen/chatlist/ChatListComponents.kt:176` |
| 品牌色体系 | Telegram 蓝 / 自定义主题 | 毛豆（Maodou）自有配色 + 三套主题族 | 品牌资产不可替换；本文档只记几何，不把 TG 色值当目标 | MD:`ui/theme/ThemeStyle.kt:29` |
| 无障碍加高 | TG 无障碍主要落在字号缩放（`SharedConfig.fontSize`） | Maodouchat 额外保证气泡前景对比度 ≥ WCAG AA | TG 的气泡前景对比在深色气泡下不达标；这是能力增强，不是几何回退 | MD:`ui/component/BubbleThemeTokens.kt:120` |
| 气泡内文字边距 | 水平随 `bubbleRadius` 派生（11/17 + 1/2），垂直固定 8dp | 水平按 TG 派生 13/19dp，垂直固定 8dp | 垂直固定值保证行高可预测；水平已按 TG 派生（第 16 轮落地） | MD:`ui/component/TextBubbleHelpers.kt:55`、MD:`ui/component/TextMessageBubble.kt:195`、TG:`ui/Cells/ChatMessageCell.java:13856`–TG:`ui/Cells/ChatMessageCell.java:13860` |
| 角尾替代三角尾 | 无组尾侧 `minRad = dp(4)` + 贴近角 3dp | 贴近角 3dp；组内相接角也收到 3dp | 三角尾在 Compose 圆角裁剪下需要自定义 Path，成本高于收益；组内角 1dp 差留作已知差异 | MD:`ui/component/TextBubbleHelpers.kt:111`、TG:`ui/Cells/ChatMessageCell.java:10275`、TG:`ui/Cells/ChatMessageCell.java:10286` |
| 气泡内时间戳 | 气泡内右下角独立绘制（`timeX` 由背景宽反推） | 正文末尾行内 span（12sp，两空格分隔） | 行内 span 随正文自然折行，避免长文本把时间挤出气泡；第 16 轮核实后仍保留 | MD:`ui/component/RichTextBubble.kt:31` |
| 消息状态图标位置 | 气泡内右下 | 气泡外、消息行底部独立行 | 状态图标外置后不会被长消息遮挡，也更易做无障碍朗读 | MD:`ui/component/UnifiedBubbleChrome.kt:196` |
| 副标题允许两行 | 副标题恒 1 行 | 副标题最多 2 行 | 群聊预览信息密度高；代价是行高不固定（表 1 已记） | MD:`ui/screen/chatlist/ChatListComponents.kt:222` |
| 卡片式设置页 | 整行列表 + 分隔线 | 分组卡片（`MaodouListCard`） | 毛豆设计语言的既定形态；Telegram 的分隔线列表在毛豆主题下层级感弱 | MD:`ui/screen/settings/SettingsScreen.kt:227` |
| 设置二级页的副标题行 | TG 用 `TextCheckCell` 的 value 第二行（64dp，`EXACTLY` 硬压） | Maodou 行用 title + subtitle 两行自然高（设备 71.62dp 单行副标题 / 91.81dp 双行副标题） | 没有 TG 的「value 第二行」组件；Maodou 的自然高高于 64dp，强压到 64 会裁掉内容，所以保持自适应（第 22 轮撤回「57.33 仍低于 64」的旧结论） | MD:`ui/screen/settings/SettingsNotification.kt:168`–MD:`ui/screen/settings/SettingsNotification.kt:176`、TG:`ui/Cells/TextCheckCell.java:153` |
| 设置二级页的开关 | TG 设置行专用 `Switch` 37×20dp | 统一 Mochi 开关（实测 64×28dp） | 全 App 一套开关形态；缩小会损失触摸区与跨平台一致性 | MD:`ui/component/mochi/MaodouMochiControls.kt:213`、TG:`ui/Cells/TextCheckCell.java:127` |
| 设置二级页的行首图标块 | 三个二级页均无行首图标 | 部分行用 32dp 图标块 + 18dp 图标 | 毛豆设置页的视觉层级；TG 侧没有可对照的图标块值 | MD:`ui/component/mochi/MaodouMochiList.kt:96`、TG:`ui/NotificationsSettingsActivity.java:965`–TG:`ui/NotificationsSettingsActivity.java:980` |
| 长按会话菜单 | 3 项（置顶 / 免打扰 / 删除） | 17 项超集（多选、归档、收藏、共享媒体、复制 ID…） | 我们的服务端能力比 TG 多（收藏、共享媒体、复制 ID 便于排障）；TG 的 3 项我们全覆盖 | MD:`ui/screen/chatlist/ChatListScreenDialogs.kt:65` |
| 双向滑动 | 左滑单动作（6 选 1） | 右滑=置顶+已读，左滑=免打扰+归档+删除 | 我们没有 TG 的「滑动动作全局配置」入口，双向直接暴露高频动作；用户更少设置步骤 | MD:`ui/component/SwipeableChatItem.kt:193`、MD:`ui/component/SwipeableChatItem.kt:231` |
| 通话记录的三档过滤 | 没有「全部 / 未接 / 已拨」chip，只有主 tab 的 Calls 入口 + 顶栏菜单隐藏该 tab | 列表顶部三档 `FilterChip` | MD 的未接来电是本地记录（`CallLogStore`），三档过滤是最省的筛选方式；TG 的未接依赖服务端 `phoneCallDiscardReasonMissed`，MD 没有可比字段 | MD:`ui/screen/call/CallHistoryScreen.kt:151`–MD:`ui/screen/call/CallHistoryScreen.kt:173`、TG:`ui/CallLogActivity.java:733` |
| 通话页时长放大 | 计时器与状态文字同为 15dp，结束态也不放大 | 通话中把时长套 30sp span，结束态用 `headlineMedium` 18sp | 通话页主信息就是时长，深色全屏下 15dp 太弱；这是 MD 的有意强调，不是几何抄错 | MD:`ui/screen/call/CallContactHeader.kt:93`–MD:`ui/screen/call/CallContactHeader.kt:100`、MD:`ui/screen/call/CallContactHeader.kt:141`、TG:`ui/Components/voip/VoIPTimerView.java:41` |
| 通话页单页覆盖单聊 + 群通话 | 1:1 走 `VoIPFragment`，群通话走 `GroupCallActivity`（按钮 50dp） | 同一个 `CallScreen`，群通话用网格 + 同一套控制键 | MD 的群通话是「多人音频」，不需要 TG 的群视频网格手势/固定 50dp 群按钮；两套页面会让状态机翻倍 | MD:`ui/screen/call/CallScreen.kt:60`–MD:`ui/screen/call/CallScreen.kt:134`、TG:`ui/GroupCallActivity.java:4250` |
| 卡片式联系人列表 | 整行列表 + 分隔线，段内 12dp 内缩圆角 | 分组卡片（`Surface` + `Radius.card`），卡片 16dp 外边距 | 与「卡片式设置页」同一套毛豆语言；代价是行内几何对齐后绝对左缘仍 +16dp | MD:`ui/screen/contacts/ContactsMainContent.kt:278`–MD:`ui/screen/contacts/ContactsMainContent.kt:293`、TG:`ui/ContactsActivity.java:414` |
| Telegram 独有功能（付费 / 频道 / 贴纸商店 / Passport） | 有完整入口与设置项 | 不做 | 自建服务端，无 Stars 结算、无 Passport KYC 体系、无官方贴纸商店 | 见表 3 |

## 表 3：未对齐功能清单（Telegram 有、我们没有；只列事实）

| 能力 | Telegram 事实 | Telegram 源文件:行号 | Maodouchat 现状 |
| --- | --- | --- | --- |
| 滑动动作全局配置 | 设置里可从 6 个动作中选 1 个作为左滑动作 | TG:`ui/Components/SwipeGestureSettingsView.java:30`–TG:`ui/Components/SwipeGestureSettingsView.java:35` | 已对齐（第 15 轮，见 15.3）：设置 → 通用 → 左滑动作，6 选 1；另保留 MD 的「默认三项」 |
| 聊天列表三行模式 | 可切到三行布局（行高 76dp，全局设置） | TG:`ui/Cells/DialogCell.java:1058`、TG:`ui/ThemeActivity.java:2388` | 不适用（第 15 轮，见 15.2）：MD 副标题本就最多 2 行、行高自然 74dp，已是三行密度 |
| 长按会话的「文件夹」动作 | 长按菜单第一项是「加入文件夹」（`FilterAddTo`） | TG:`ui/DialogsActivity.java:8652`–TG:`ui/DialogsActivity.java:8660` | 位次已对齐（第 16 轮：文件夹排第一项）；仍是 MD 的「移动到文件夹」对话框，TG 的多文件夹体系未建 |
| 消息「在主题中查看」 | 长按消息可跳到该消息所属话题 | TG:`ui/ChatActivity.java:46015`（同分支 `ViewInTopic`） | 无 |
| 消息「查看回复 / 查看讨论串」 | 群聊内可进入话题串 | TG:`ui/ChatActivity.java:46005` | 有（客户端本地话题串第一期）：长按菜单「查看回复」（回复/复制之后、转发之前，仅该消息有回复时出现）打开全屏串视图：根 + 全部后代回复（含嵌套，时间升序、按层级缩进），底部输入自动 replyTo 根消息，点回复关闭串并回主列表定位高亮。MD:`ui/screen/chatdetail/ChatDetailMessageActionsReplies.kt`、`ChatDetailThreadView.kt` |
| 消息「翻译」内置 | 长按消息可翻译 | TG:`ui/ChatActivity.java:46024` | 有 AI 翻译入口，但不在长按菜单的固定位次上（MD:`ui/screen/chatdetail/ChatDetailMessageAiActions.kt:64`） |
| 消息「举报」 | 长按消息可举报（删除前一项） | TG:`ui/ChatActivity.java:46044` | 有且位次一致（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:150`，紧接「删除」`MD:...:157`）；TG 的引用行号已漂移，见第 16 轮说明 |
| 面板项副标题 | 操作项支持 13sp 副标题 | TG:`ui/ActionBar/ActionBarMenuSubItem.java:365` | 无 |
| 消息已读详情（谁看过） | 长按消息可看已读成员列表 | TG:`ui/ChatActivity.java:31641` | 有（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:110`） |
| 表情回应（消息级 reaction） | 消息可加表情回应并显示汇总 | TG:`ui/ChatActivity.java:31872` | 有（MD:`ui/screen/chatdetail/ChatDetailMessageActionsSheet.kt:83`） |
| 消息撤回时限提示 | 撤回项附带剩余分钟数 | TG:`ui/ChatActivity.java:46069`（分支 `Remove`） | 有（MD:`ui/screen/chatdetail/ChatDetailMessageManageActions.kt:138`） |
| 付费 / Stars | 消息可标价、群组订阅、Stars 余额、Stars 余额 | TG:`ui/ChatActivity.java:45956` | 无 |
| 频道 / 广播 | 频道订阅、发布者身份、频道内管理 | TG:`ui/DialogsActivity.java:5240` | 部分（MD 有 `chat_create_channel` 入口，MD:`ui/screen/chatlist/ChatListFab.kt:78`），频道语义（订阅/发布）未对齐 |
| 贴纸商店 / 贴纸包管理 | 内置贴纸商店、贴纸包编辑 | TG:`ui/DialogsActivity.java:5189` | 只有表情面板，无商店 |
| Telegram Passport | KYC 身份认证 | — （Passport 为独立 WebApp 模块） | 无 |
| 故事（Stories） | 会话列表顶部故事条、故事录制 | TG:`ui/DialogsActivity.java:5166`、TG:`ui/DialogsActivity.java:5189` | 文字故事已跨设备端到端落地（故事条、查看器、发布、隐私/密友、过期清理与同步）；媒体/语音录制仍缺 |
| 消息搜索面板 | 聊天内搜索面板 + 过滤标签 | TG:`ui/DialogsActivity.java:8294` | 有独立搜索页，非面板 |
| 消息线程回复计数徽章 | 消息旁显示回复数 | TG:`ui/ChatActivity.java:46005` | 有：气泡时间戳行显示直接回复数（0 条不显示），数据来自本地 Room 一次 GROUP BY 批量查询（`messages.replyToId` 列 + `(chatId, replyToId)` 索引，Room 49→50）。MD:`ui/component/ReplyCountBadge.kt`、`TextMessageBubble.kt`、`data/local/dao/MessageTimelineDao.kt` |
| 通话结束评分 | 结束态弹 1–5 星评分（`RateCallLayout`） | TG:`ui/VoIPFragment.java:1049`、TG:`ui/Components/voip/RateCallLayout.java:32` | 已实现本地评分卡（`CallRatingPolicy` / `CallRatingCard` / 账号隔离 `CallRatingPreferences` + 通话历史星级回显）；不上传服务端 |
| 通话页表情 / 贴纸动画 | 通话中可发动画表情（`EmojiRationalLayout`，304dp 宽） | TG:`ui/VoIPFragment.java:1056` | 无（需要表情资源与发送通道） |

## 抽取覆盖的 Telegram 源文件清单

除 `res/drawable/*` 外全部位于 `reference/Telegram/TMessagesProj/src/main/java/org/telegram/`
（资源路径相对 `TMessagesProj/src/main/`；只读引用，本轮未做任何修改）。

| 文件 | 引用行数 | 用到的行号 |
| --- | --- | --- |
| `ui/Cells/DialogCell.java` | 26 | 172–176, 759, 1058, 1289–1291, 1293, 1311, 1313, 2332, 2497, 2513, 2536, 2557, 2559, 2581, 4106, 4110, 4234, 4241–4242, 4644 |
| `ui/ActionBar/Theme.java` | 7 | 7514, 7521, 7622, 8035, 8132, 8408, 8414 |
| `ui/DialogsActivity.java` | 18 | 2684, 2689, 2693, 5166, 5189, 5240, 8294, 8652, 8656, 8660, 8680, 8689, 8758, 8809, 8819, 8830, 8839, 8844 |
| `ui/Components/SwipeGestureSettingsView.java` | 2 | 30, 35 |
| `ui/Components/FragmentFloatingButton.java` | 3 | 220, 224, 229 |
| `ui/Cells/ChatMessageCell.java` | 15 | 7399, 7401, 10275, 10286, 10308, 10324, 11002–11003, 12313, 12324, 13804, 13806, 13856, 13860, 13881 |
| `messenger/SharedConfig.java` | 2 | 318, 320 |
| `ui/Components/ChatActivityEnterView.java` | 4 | 2718, 2721, 2755, 6471 |
| `ui/ChatActivity.java` | 12 | 1886, 31641, 31872, 45956, 46000, 46005, 46015, 46019, 46024, 46029, 46044, 46069 |
| `ui/Cells/ChatActionCell.java` | 3 | 1811, 1817, 1900 |
| `ui/ActionBar/ActionBarMenuSubItem.java` | 5 | 61, 110, 140, 143, 365 |
| `ui/Cells/HeaderCell.java` | 5 | 44, 49, 94–95, 98 |
| `ui/SettingsActivity.java` | 8 | 1174, 1180, 1184, 1188, 1195, 1240, 1307, 1325 |
| `ui/Cells/TextCell.java` | 5 | 64, 100, 107, 115, 186 |
| `ui/Cells/ProfileSearchCell.java` | 5 | 396, 458, 553, 726, 751 |
| `messenger/AndroidUtilities.java` | 1 | 398 |
| `ui/CallLogActivity.java` | 3 | 458, 733, 760 |
| `res/drawable/menu_call_create_2_24.xml` | 1 | 3 |
| `ui/VoIPFragment.java` | 7 | 1020, 1023, 1049, 1053, 1056, 1065, 1147 |
| `ui/Components/voip/ImageWithWavesView.java` | 1 | 35 |
| `ui/Components/voip/VoIpSwitchLayout.java` | 2 | 57, 256 |
| `ui/Components/voip/AcceptDeclineView.java` | 1 | 106 |
| `ui/Components/voip/VoIPButtonsLayout.java` | 1 | 45 |
| `ui/Components/voip/VoIPStatusTextView.java` | 1 | 54 |
| `ui/Components/voip/VoIPTimerView.java` | 1 | 41 |
| `ui/GroupCallActivity.java` | 1 | 4250 |
| `ui/Cells/UserCell.java` | 5 | 250, 485, 487, 490, 501 |
| `ui/Adapters/ContactsAdapter.java` | 1 | 562 |
| `ui/ContactsActivity.java` | 1 | 414 |
| `ui/Components/RecyclerListView.java` | 1 | 3505 |
| `ui/Cells/LetterSectionCell.java` | 2 | 31, 34 |
| `ui/ThemeActivity.java` | 1 | 2388 |
| `ui/Components/voip/RateCallLayout.java` | 1 | 32 |

合计 **33 个 Telegram 源文件**（第 17 轮新增 14 个）、**152 个不同行号**。

## Maodouchat 侧「数值未定位」项清单

| 界面元素 | 原因 | 建议定位方式 |
| --- | --- | --- |
| 设置页行标题 / 副标题 / 值字号、行内左右边距、卡片圆角 | 行组件由外部依赖 `io.github.feice11:mochi-compose:0.3.0` 提供，仓库内无源码（`app/build.gradle.kts:334`） | 打开 mochi-compose 0.3.0 源码，定位 `MochiListRow` / `MochiListCard` 的默认 `TextStyle` 与 `Shape` |
| ~~长按会话菜单项高度 / 最小宽度~~ | 已落地：`widthIn(min = 160dp)`（第 16 轮），项高由 M3 `DropdownMenuItem` 自然 48dp | — |
| ~~未读徽章圆角~~ | 已落地 `DesignShapes.full`（胶囊）；最小宽度保持 M3 自适应（表 1 记 `结构差异`） | — |
| ~~浮动按钮尺寸（56dp）~~ | 已落地 48dp + 右 20 / 下 14（第 14 轮，`ChatListItemParityGeometryTest` 锚定） | — |
| ~~长按消息面板项高度（48dp）~~ | 已落地 `heightIn(min = 48dp)`（第 16 轮） | — |
| ~~会话行高（双行副标题 85dp）~~ | 已实测：单行 74dp、两行副标题约 81dp（20 + 3 + 2×20 + 18 内边距），不再是 85dp | — |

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
| 通话页控制键之间的间距（第 17 轮） | `VoIPButtonsLayout` 按 `(width / childCount − childWidth) / 2` 均分（`:45`），没有固定 dp 常量 |
| 通话结束态时长字号（第 17 轮） | 结束时仍由 `VoIPTimerView`（15dp）绘制（`ui/Components/voip/VoIPTimerView.java:41`），没有独立的「放大」分支可引用 |

## 验证记录

- 变更范围：`git diff --stat origin/main...HEAD` 只含 `docs/telegram-parity.md`。
- 行数（第 17 轮后）：表 1 = **95 行**（A 会话列表 29 + B 聊天详情 25 + C 设置一级页 15 + D 通话记录/通话页 17 + E 联系人页 9）；表 2 = **16 行**；表 3 = **20 行**。
- 抽取来源：Telegram **28 个源文件 / 112 条带行号取值**（清单见上）；Maodouchat 侧 **26 个源文件**。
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
（2026-12-14 说明：这里的「下一轮」指**人工按需推进**的后续批次，不是夜间自动循环；
原先驱动该循环的 automation 已由 owner 停用。）

1. 会话列表副标题 14sp → 16sp、标题 16sp → 17sp、时间戳 11sp → 12sp（表 1 A 组，3 处字号）。
2. 气泡最大宽度口径改为 `min(w, h) − 80dp`（当前 `屏宽 × 0.78` 在宽屏上气泡过宽、在窄屏上与 TG 不一致）。
3. 会话行高 72dp → 70dp、头像 52dp → 56dp、头像与文本间距 12dp → 16dp（列表密度与 TG 对齐）。
4. 置顶图标从标题行右侧移到行左侧 14dp（位置错位是列表里最刺眼的差异之一）。
5. 滑动触发阈值从「76dp 固定值」改为「行宽 45%」，并补速度阈值（TG:`ui/DialogsActivity.java:2684`、`:2689`）。
6. 未读徽章改胶囊形 + 13sp 文字（TG:`ui/Cells/DialogCell.java:4644`、TG:`ui/ActionBar/Theme.java:7521`）。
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

输入框这项目前**没有视觉差异**，自然高由 24dp 行高 + 上下各 10dp 得到，改的是失效下限，
防止字号/内边距被收紧时塌回 42dp。像素对照与尺寸证据见 `docs/screenshots/render-r14/`。

## 第 15 轮（2026-12-08）：表 2/3 的结构与交互差异

### 15.1 截图证据改为真实设备渲染（登录问题已解决）

- 设备 `emulator-5558`，1080×2424 / 420dpi（`px ÷ 2.625 = dp`），debug APK。
- 服务器：从模拟器访问 `10.0.0.145:8080` **不可达**（`Connection failed`），
  改用 AVD 的宿主别名 `http://10.0.2.2:8080` 后 `Test connection` 返回 `Connected. Server applied.`。
  账号 `alex@example.com` / `password123` 登录成功，进入会话列表。
- 设备实测（本轮新采）：会话行高 194px = **73.9dp**、头像 147px = **56.0dp**、
  头像左边缘 29px = **11.0dp**，与 14.2 的 74 / 56 / 11 一致。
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

## 第 16 轮（2026-12-08）：面板项高度、会话菜单顺序、气泡内边距

### 16.1 复核方法

- **TG 侧**：继续按 v13.0.2 逐条回读。上一轮已提示行号 ±4 漂移，本轮发现旧表有 6 处引用已完全失效
  （指向别的代码块），一律以回读结果为准，清单见 16.4。
- **MD 侧**：代码 + Robolectric 固定宽渲染（`@Config(qualifiers = "w411dp-h1600dp")`，density 1）
  与设备 `emulator-5556`（AVD `test` 只读副本、Metal、1080×2424 / 420dpi），`px ÷ 2.625 = dp`。

### 16.2 已落地（三项）

| 项 | 改前 | 改后 | 守卫 |
| --- | --- | --- | --- |
| 长按面板项高度 | 只有「选择 / 回复 / 取消」显式 48dp，复制组、AI 组、管理组用 M3 `TextButton` 默认 | 全部走 `MessageActionSheetRowModifier`（`fillMaxWidth().heightIn(min = 48dp)`） | `MessageActionSheetGeometryTest`：空内容行 = 48dp；三组共 15 个可点击项实测 52dp（Robolectric），落在 TG 单行 48 与多行 56 之间 |
| 会话长按菜单顺序 | 多选 → 全部已读 → 置顶 → 免打扰 → 密聊 → 静音至 → 归档 → 标记已读 → … → 文件夹 → 删除 | 文件夹 → 标记已读 → 置顶 → 免打扰 → 静音至 → 多选 → … → 收藏 → 删除 | `ChatListMenuOrderTest`：TG 四动作（文件夹/已读/置顶/免打扰）严格递增且全部排在 MD 独有项之前；删除仍是最后一项 |
| 会话长按菜单最小宽 | `DropdownMenu` 无宽度约束 | `Modifier.widthIn(min = 160dp)`（`Size.chatListMenuMinWidth`） | 同上测试断言源码带该 modifier + token = 160dp |
| 气泡正文水平内边距 | 固定 8dp（左右） | 11dp + 圆角档位（本人 / 对方组中）、17dp + 档位（对方组尾）；默认主题 13dp / 19dp | `BubbleGeometryParityTest` 纯函数 7 组断言；`BubbleTextInsetRenderTest` 同一正文的对方组尾气泡比本人气泡宽 12dp（每侧 +6dp） |

说明：面板项在设备上的自然高就是 M3 的 48dp 交互下限（16.6 实测每行 126px = 48.0dp），
`heightIn(min = 48dp)` 是把这条行为写成显式地板，不是改变视觉。Robolectric 的字形度量偏大
（16sp 正文量到 36dp），所以离线渲染是 52dp；两种口径都记下来，不把 52 当作目标值。

气泡内边距的档位输入用「实际绘制圆角」：默认 15dp → +2dp，TG 主题 14dp → +1dp，大圆角 22dp → +2dp。
TG 的阈值读的是 `SharedConfig.bubbleRadius`（默认 17，绘制时 −2）；MD 没有独立标称值，只能取绘制值。

### 16.3 核实但未改（附原因）

- **气泡内时间戳：仍用行内 span，不改独立绘制。** TG 是 `timeX = 背景宽 − 9dp − 时间宽`
  （`ui/Cells/ChatMessageCell.java:13806` 附近的 `layoutTime`），MD 是正文末尾 12sp span（两个空格分隔）。
  这是表 2 已登记的结构差异：行内 span 随正文自然折行，长文本不会把时间挤出气泡；改成独立绘制要重写
  `RichTextBubble` 的最后一行排版，收益只有位置一致。**保留**。
- **「收件侧 dp(6) 斜边」不存在。** 旧表引用的 `ChatMessageCell.java:13418-13419` 现在是 `onceFire`
  一次性动画绘制；全文件没有给气泡画 6dp 斜边。v13.0.2 的实际做法是：
  - 贴近角 `nearRad = Math.min(dp(3), rad)`（`:10275`），用于组首/组尾；
  - 组内相接角 `minRad = dp(4)`（`:10286`、`:10308-10324`）；
  - 收件文本气泡左下角恒为 `nearRad`（`:10327-10334` 的 `!mediaBackground && !isOutOwner` 分支）。
  MD 只有「组边缘」一个布尔，无法区分组首/组中/组尾，统一收到 3dp（TG 组内是 4dp）。差 1dp，
  且改动要重做分组模型，本轮**不改**，登记为已知差异。
- **消息面板顺序：不改。** 旧表引用的 `ChatActivity.java:46000-46069` 现在全部落在
  「链接/文本选择」的 `options.add(...)` 里（`menu_instant_view`、`msg_copy` 等），不是消息长按菜单。
  回读 v13.0.2 的 `createMenu`（`:32314` 起）可以看到：回复恒为第一项（`:47311` / `:47361` / `:47743`），
  删除恒为最后一项（`:47380` / `:47737` / `:47827`），置顶→翻译→编辑→举报的相对顺序见
  `:47326-47355` 与 `:47683-47731`。MD 的管理组（转发→星标→置顶→提醒→重试→已读详情→信息→编辑→
  撤回→举报→删除）与这个相对顺序一致；唯一倒置是「翻译」在 AI 分区、排在置顶之前。把翻译拆出 AI 分区
  会破坏「AI 场景入口」的分组，收益不抵成本，**保留**并记录。

### 16.4 旧引用失效清单（本轮重记）

| 旧表引用 | 现在指向 | 正确引用 |
| --- | --- | --- |
| `ChatMessageCell.java:11007`（nearRad） | 无关的 `setInvalidateSpoilersParent` | `:10275` |
| `ChatMessageCell.java:13736-13740`（extraTextX） | 一次性动画 `onceFire` | `:12313-12324` |
| `ChatMessageCell.java:13418-13419`（6dp 斜边） | `onceFire` 绘制 | 不存在；组内角在 `:10286` |
| `DialogsActivity.java:8711/8772/8793`（菜单项） | 置顶项的内部逻辑 | 顺序 `:8660/8689/8809/8830/8844` |
| `DialogsActivity.java:8717/8778/8798`（160dp） | 同上 | `:8656/8680/8758/8819/8839` |
| `ActionBarMenuSubItem.java:51/127`（48dp） | `selectorRad` / `setAnimatedIcon` | `:61`（`itemHeight`）、`:140`（`onMeasure`） |
| `ChatActivity.java:46000-46069`（消息菜单顺序） | 链接/文本选择菜单 | 长按菜单在 `:32314` 起的 `createMenu` |

### 16.5 表 3 剩余项评估

本轮把表 3 里「位次」类的两行改判为已对齐：长按会话的「文件夹」现在是菜单第一项
（对应 TG `FilterAddTo`），消息「举报」紧接「删除」之前（与 TG 一致）。
剩下的表 3 项都需要新服务端/产品能力，**没有工作量最小的可落地项**：

- 付费/Stars、频道/广播、贴纸商店、故事：服务端或完整新模块；
- 「在主题中查看」「查看回复/讨论串」：MD 没有话题/线程模型，不是前端改动；
- 「翻译」固定位次：能力已有，只是分组位置不同（见 16.3），拆组会破坏 AI 入口。

### 16.6 设备证据（emulator-5556，1080×2424 / 420dpi，`px ÷ 2.625 = dp`）

- 服务器 `http://10.0.2.2:8080` → `Test connection` 返回 `Connected. Server applied.`；
  `alex@example.com` 登录成功（截图见目录）。截图：`docs/screenshots/render-r16/`。
- **会话长按菜单顺序**（`01-chatlist-longpress-menu.png`，实测文案顺序）：
  Manage folders → Mark as unread → Pin → Mute notifications → Mute until → Select multiple →
  Start secret chat → Archive → Delete cache on this device → View shared media → Copy chat name →
  Copy chat ID → View profile → View starred → Delete。
  弹层宽 **502px = 191.2dp**（内容驱动，≥ 160dp 下限；最长项是 "Delete cache on this device"），
  每行 **126px = 48.0dp**。
- **消息长按面板**（`02-message-actions-top.png`、`03-message-actions-bottom.png`）：
  每个可点击行 **126px = 48.0dp**，行距 4dp（节距 137px = 52.2dp）。
  带副标题的「Unsend / 5 min left」行同样 **48.0dp**：正文 43px = 16.4dp + 副标题 40px = 15.2dp，
  正好挤进 32dp 内容区，与 TG 把副标题压进同一条 48dp 行的做法一致，比 Robolectric 的 88dp 更可信。
- **气泡正文内边距**（`04-own-bubble-13dp-inset.png`）：自发气泡左缘 791px、正文左缘 825px →
  **34px = 12.95dp ≈ 13dp**（11 + 2）；右缘 1047 − 1014 = **33px = 12.6dp**。改前是 8dp（21px）。
  行内时间戳仍是 `hello  08:44`（12sp），未改独立绘制。
- **第 15 轮记录的修正**：上一轮写「长按失败气泡只弹 `Send failed` 对话框，打不开操作面板」。
  本轮同一台设备、同样的 E2EE 未就绪状态（`Encryption isn't ready yet`）下，长按失败气泡**可以**
  打开完整面板（`02/03` 两张截图就是设备渲染，不是 Robolectric）。上一轮的结论只在那次会话里成立，
  已在 15.1 之外按本轮实测修正。

## 第 17 轮（2026-12-08）：D/E 两组扩表 + 三处通话/联系人几何

### 17.1 复核方法

- **TG 侧**：`reference/Telegram` 当前 HEAD 是 `7606ec2c4`（`update to 13.4.4 (7407)`，2026-12-04），
  不是本文开头写的 v13.0.2。本轮 D/E 两组的 `TG:` 行号全部按这个 HEAD 逐行回读，
  `sed -n '<line>p'` 的原文贴在 PR 描述里。
- **MD 侧**：代码 + Robolectric 固定窗口（`@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")`）。
  注意本组是 **density 3.0**（xxhdpi），所以 `px ÷ 3 = dp`；第 16 轮设备截图的 `÷2.625` 只适用于那台 420dpi 设备。
- **只落地有明确 TG 依据的几何**：字号/字重类差异（通话标题 28dp、联系人姓名 15dp）没有可引用的
  目标 token，一律记为 `轻微/明显` 但不改。

### 17.2 已落地（三项，三个 commit）

| 项 | 改前 | 改后 | 守卫 |
| --- | --- | --- | --- |
| 通话记录行几何 | 行高 66、头像 40、左 16、文本 68、回拨位 24 | 行高 **56**、头像 **44**、左 **14**、文本 **72**、回拨位 **48**（图标 24） | `CallHistoryRowGeometryTest` 三项；回退后实测红（56→66、72→68、48→24） |
| 联系人行几何 | 行高 68、头像 48、文本 76 | 行高 **56**、头像 **44**、文本 **72** | `ContactRowGeometryTest` 三项；回退后实测红（56→68、72→76） |
| 通话页几何 | 头像 64（Box 112）、控制键 56、挂断 72、来电 72 | 头像 **135**、控制键 **53.5**、挂断 **52**、来电 **60** | `CallScreenGeometryTest` 四项；回退后实测红（135→64、53.5→56、60→72） |

新增 token：`Size.callHistoryTile/callHistoryCallback/callHistoryCallbackIcon`、`Size.contactRowAvatar`、
`Size.callPeerAvatar/callControlButton/callEndButton/callAcceptDeclineButton`；
新增 `AvatarSize.CONTACT_ROW`（44dp）/ `AvatarSize.CALL_PEER`（135dp）。

`CallTokenLiteralRatchetTest` 的冻结值 **8 → 5**（112dp、56dp、18dp 三处迁到 token），只降不升；
`ContactsBaselineTest` 与 `PageBaselinesTest` 的 scope 计数未变（contacts 31/401、calllog 35/475）。

### 17.3 核实但未改（附原因）

- **字号类**：通话记录标题 15dp（`ProfileSearchCell.java:553`）vs MD `bodyLarge` 16sp；
  通话页姓名 28dp（`VoIPFragment.java:1023`）vs MD `headlineSmall` 17sp；
  联系人姓名 15dp / 副标题 13dp（`UserCell.java:485`、`:487`）vs MD 16sp / 12sp。
  这些差 1–11sp 都有 TG 依据；第 18 轮已按屏落进 `CallTypography` / `ContactsTypography`（见 18.2）。
- **通话页时长放大**：TG 计时器 15dp（`VoIPTimerView.java:41`），MD 通话中 30sp span、结束态 18sp。
  这是 MD 的有意强调，登记在表 2，不按 TG 收到 15sp。
- **通话记录三档过滤**：TG 的 Calls 页没有「全部/未接/已拨」chip（只有主 tab + 顶栏隐藏）。
  MD 的未接是本地 `CallLogStore` 记录，三档过滤是最省的筛选方式；登记在表 2，不硬造 TG 结构。
- **联系人分组字母条**：TG `LetterSectionCell` 22dp 粗体、段高 64dp（`LetterSectionCell.java:34`、`:31`）；
  MD 是 13sp SemiBold 字母条、无固定段高。差 9sp 且高度模型不同，改动会改变整页滚动密度，
  非「低成本」，记表 1 E 组 `明显` 并转表 3。
- **通话页控制键间距**：TG `VoIPButtonsLayout` 按 `(width / childCount - childWidth) / 2` 均分
  （`VoIPButtonsLayout.java:45`），没有固定间距常量；MD 固定 14dp。411dp 宽下 TG 的槽距约 17dp，
  与 MD 的 14dp 不同口径，记 `未定位`，不改。

### 17.4 表/源码冲突与本轮修正

- **本文开头写的「Telegram v13.0.2」已过期**：仓库里实际是 `7606ec2c4` = v13.4.4。
  第 14–16 轮的 ±4 行号漂移就是这个版本差造成的；D/E 两组按新 HEAD 写。
- **联系人行不是「头像 46dp、左 15dp」**：`UserCell` 默认构造确实是 46dp / 7+padding，
  但联系人页 `ContactsAdapter.java:478` 调了 `setCallCellStyle(58)`，`:562` 又按默认时间排序
  覆盖成 `setAvatarPadding(7, 1)`，真正生效的是 **44dp / 左 14 / 文本 72 / 行高 56**。
  按默认构造填表会得出「头像 46、行高 58」的错误目标。
- **通话记录头像是 44dp，不是 46dp**：`ProfileSearchCell.java:751` 的 `callCellStyle` 分支
  是 44×44（左 14、上 6），46dp 是默认（非通话）分支。
- **`dialogs_pinnedDrawable` 的左侧位置只在拖拽/RTL 生效**（`DialogCell.java:2557`–`:2559`），
  默认两行布局在时间带里画（`:4234`–`:4242`）；表 1 A 组「置顶图标位置」已按此改判为 `一致`。
- **表 1 A 组的旧值已全部改写**：行高 72→74、头像 52→56、左 14→11、间距 12→16、
  标题 16sp→17sp、副标题 14sp→16sp、时间戳 11sp→12sp、徽章 11sp→13sp 且胶囊、
  置顶钉 13→14dp、左滑阈值「动作宽 45%」→「行宽 45%」、逃逸速度「无」→3500、
  FAB 56→48、FAB 边距「未定位」→右 20/下 14。这些是第 14–16 轮已落地、表未同步的行。

### 17.5 本轮没有设备截图

第 17 轮的三项改动都是几何值，由 Robolectric 固定窗口 + 守卫测试锚定（17.2）；
通话页需要两端在线才能进入，`emulator-5556` 没有第二台对端，本轮没有新增设备截图，
因此不为这几项声称「设备已验证」。行高/头像等数值以 JVM 实测为准；设备复验留给下一轮
（可补「通话记录行 56dp 与列表密度」）。

## 第 18 轮（2026-12-08）：Typography 扩档（通话/联系人四样式）

### 18.1 复核方法

- **TG 侧**：`reference/Telegram` 当前 HEAD 是 `7606ec2c4`（v13.4.4），
  `ProfileSearchCell.java:553`/`:726`、`VoIPFragment.java:1023`、`VoIPTimerView.java:41`、
  `UserCell.java:485`/`:487`、`LetterSectionCell.java:34`/`:36`/`:37` 逐行回读。
- **MD 侧**：代码 + Robolectric 固定窗口（`@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")`）。
  本组 density 3.0，`px ÷ 3 = dp`。

### 18.2 已落地（两项 + 字母条）

| 项 | 改前 | 改后 | 守卫 |
| --- | --- | --- | --- |
| 通话记录标题 | 16sp Normal / 24sp（`bodyLarge`） | **15sp Bold / 20sp** | `CallTypographyTest` 值断言 |
| 通话记录副标题 | 13sp Normal / 18sp（`bodySmall`） | 13sp Normal / 18sp（同值，样式身份化） | 同上 |
| 通话页姓名 | 17sp SemiBold / 22sp（`headlineSmall`） | **28sp Medium / 34sp** | 同上 |
| 通话页状态行 | 16sp Normal / 24sp | **15sp Normal / 20sp** | 同上 |
| 联系人姓名 | 16sp Medium / 24sp | **15sp Bold / 20sp** | `ContactsTypographyTest` 值断言 |
| 联系人副标题 | 12sp Medium / 14sp | **13sp Normal / 18sp** | 同上 |
| 字母分组条 | 13sp SemiBold / 16sp / 无固定段高 | **22sp Bold / 28sp / 段高 56dp** | 同上 + 首屏密度 |

新增 token：`Size.contactsLetterSectionHeight`（56dp）。
通话页时长 30sp 强调收进 `CallDurationEmphasisSpanStyle`，来源仍是 `CallContactHeader` 的
`AnnotatedString` span（表 2 有意保留）。

### 18.3 实测

- **首屏可见联系人行数**：11 → 10（360×640，3 组×8 行，header 36→56dp）。
  640dp 里最后一行仍露出 24dp；段高增加只把可视窗口整体下移，没有明显变差，保留 56dp。
- **滚动 20 行 scope 计数**：`contacts_scroll_20_rows` 401 → 401（`ContactsBaselineTest`）。
- **字号棘轮**：`CallTypographyTest` 冻结 `call/** + contacts/**` 的 `.sp` 字面量 18 处
  （CallTypography 9 + ContactsTypography 7 + ContactsAlphabetScroller 2），只许收紧。
- **行数棘轮**：`ContactsCreateAndScroll.kt` 87 → 86 行（移除 FontWeight import），
  `ClientArchitectureTest` 的 cap 同步 87 → 86。

### 18.4 为什么不做全局 Typography

`MaodouDesign.Typography` 是字号阶梯（display/headline/body/label），不是按屏语义；
直接改会波及全项目。按屏一个文件、`internal val` 可见性、每样式带 `TG:文件:行号` 注释，
与 `ChatListTypography.kt` 先例一致。

### 18.5 本轮没有设备截图

第 18 轮的值由 Robolectric JVM + 守卫测试锚定；`emulator-5556` 没有第二台对端，
通话页无法进入，因此不为这几项声称「设备已验证」。设备复验留给下一轮。

## 第 19 轮设备复验（2026-12-08）

### 19.1 环境与口径

- **模拟器**：本机 Pixel 9 AVD 的只读副本（API 36 / Android 16，arm64），Metal gfxstream；
  `emulator-5556` 自己起、自己停，共享的 `emulator-5558` 未触碰。
- **尺寸**：`wm size` = `1080x2424`，`wm density` = `420`（density 2.625）。
  因此 **`px ÷ 2.625 = dp`**；本文所有 px 都是 uiautomator 原始像素。
- **APK**：当前分支 `xalor888/md-render-loop` 的 debug APK（`assembleDebug` 后安装），
  包名 `com.maodouchat`；server 从模拟器内走 `http://10.0.2.2:8080`，
  登录 `alex@example.com` / `password123`。
- **证据**：`docs/screenshots/render-r19/session-row.png`、`call-history.png`、
  `call-page.png`、`contacts-screen.png`。

### 19.2 逐项对照

| 项 | 代码值 | 设备实测 px | 换算 dp | 是否一致 |
| --- | --- | --- | --- | --- |
| 会话行高（第 14 轮） | 74dp | 195（`[0,709][1080,904]`） | 74.29 | 一致（+0.29dp 取整） |
| 会话头像（第 14 轮） | 56dp | 147（`[29,733][176,880]`） | 56.00 | 一致 |
| 会话头像左缘（第 14 轮） | 11dp | 29 | 11.05 | 一致 |
| 通话记录行高（第 17 轮） | 56dp | 148（`[0,469][1080,617]`） | 56.38 | 一致（+0.38dp 取整） |
| 通话记录头像（第 17 轮） | 44dp | 116（`[37,485][153,601]`） | 44.19 | 一致 |
| 通话记录头像左缘（第 17 轮） | 14dp | 37 | 14.10 | 一致 |
| 通话记录文本列起点（第 17 轮） | 72dp | 190 | 72.38 | 一致 |
| 通话记录回拨位（第 17 轮） | 48dp 触摸位 / 24dp 图标 | 63（可见图标 `[965,512][1028,575]`） | 24.00 | 图标一致；触摸位 uiautomator 不暴露，存疑 |
| 联系人行高（第 20 轮复验） | 56dp | 148（`[42,1183][943,1331]`，Bob；Carol 同值） | 56.38 | 一致（+0.38dp 取整） |
| 联系人头像（第 20 轮复验） | 44dp | 116（`[79,1199][194,1314]`） | 44.19 | 一致 |
| 联系人头像左缘（第 20 轮复验） | 14dp | 79 − 42（卡片左缘）= 37 | 14.10 | 一致 |
| 字母条 22sp / 段高 56dp（第 20 轮复验） | 22sp / 56dp | 文本盒 68px；B→C 段距 295px | 25.90dp / 112.38dp | 一致（间接，见 20.2） |
| 通话记录标题 15sp Bold（第 18 轮） | 15sp / 20sp | 文本盒 47px 高 | — | 存疑：uiautomator 只给文本盒（17.9dp），不暴露 font size，无法反推 15sp |
| 联系人姓名 15sp（第 20 轮复验） | 15sp / 20sp | 文本盒 47px | — | 间接一致（见 20.2；uiautomator 不暴露字号） |

**结论**：第 14 轮与第 17 轮的会话/通话记录行、头像、文本列在设备上全部对上；
联系人相关四项已在第 20 轮种出真实联系人后复验（见 20.2），不再记为环境阻塞。
通话记录标题的字体只能由代码值与 Robolectric 字体守卫证明，设备侧无法从 uiautomator
文本盒反推字号。

### 19.3 通话页：设备只到「呼叫中」，控制键用整页 Compose 布局

设备截图 `call-page.png` 是单端「Calling…」态（另一端没有在线设备）：

- 对端头像节点 `[358,300][722,664]` = 364px = **138.7dp**；比代码 135dp 大 3.7dp，
  该节点包含头像外的光晕/描边层，不是干净的 135dp 内圆，**不作为 135dp 的设备反证**。
- 挂断键节点 `[472,2182][609,2319]` = 137px = **52.19dp**，与代码 52dp 一致。

连接态/来电态的 135dp 头像、53.5dp 控制键、52dp 挂断、60dp 接听/拒接，由
`CallScreenGeometryTest` 的**整页 Compose 布局**（`createComposeRule` + `setContent` 整个
`CallScreen`，`w411dp-h891dp-xxhdpi`）给出：135 / 53.5 / 52 / 60 全部通过。
这一组是**非设备证据、整页 Compose 布局**，不声称设备已验。

## 第 20 轮（2026-12-08）：联系人设备复验、通知页行高实测、媒体中心 G 组对照

### 20.1 环境与联系人数据的构造方式

- **模拟器**：`emulator-5556`，AVD `test` 的只读副本（`ANDROID_AVD_HOME=/tmp/avdhost`，
  `-read-only -port 5556 -gpu host`），自起自停；共享的 `emulator-5558` 未触碰。
  `wm size` = `1080x2424`，`wm density` = `420`（2.625），`font_scale` = `1.0`。
- **APK**：先 `adb install -r app/build/outputs/apk/debug/app-debug.apk`（构建于 14:12，
  即本轮 HEAD `215ad4a4b`）。装前设备上是 2026-12-01 的旧包，联系人行实测
  48dp 头像 / 67.8dp 行，这正是 19.2 里「搜索结果是 48dp 头像 / 67.8dp 行」的来源，
  它是**旧包里的 `ContactItem`**，不是另一种行组件。装新包后同一行变为 44dp / 56dp。
- **网络**：模拟器 Wi-Fi 反复掉线，`svc wifi disable` 后走蜂窝（`eth0`，默认路由
  `0.0.0.0/0 -> 10.0.2.2`）。`ping 10.0.2.2` 1/1 通；app 走 `http://10.0.2.2:8080`
  （`app/build.gradle.kts:58` 的 debug 默认值）。
- **联系人数据（全部走服务端既有 API，未改生产代码、未删既有账号）**：

  ```sh
  curl -s -X POST http://10.0.0.145:8080/api/auth/login \
    -d '{"email":"alex@example.com","password":"password123"}'      # u1 陈亚历克斯
  curl -s -X POST http://10.0.0.145:8080/api/auth/login \
    -d '{"email":"bob@example.com","password":"password123"}'        # u3 Bob Smith
  curl -s -X POST http://10.0.0.145:8080/api/auth/register \
    -d '{"name":"Carol Render","email":"carol@example.com","password":"password123"}'
  # bob/carol 各自 POST /api/friends/requests {"toUserId":"u1"}，alex 再 POST
  # /api/friends/requests/{id}/accept
  curl -s http://10.0.0.145:8080/api/friends -H "Authorization: Bearer <alex-token>"
  # → [{"id":"u3","name":"Bob Smith"},{"id":"u_ad3c21dd-...","name":"Carol Render"}]
  ```

  端点取自 `server/src/main/kotlin/.../plugins/FriendRequestSendRoutes.kt:29`、
  `FriendRequestDecisionRoutes.kt:28`、`FriendManageRoutes.kt:22`，
  注册取自 `AuthRegisterDirectRoutes.kt`（非生产环境直接注册）。
  `alice@example.com` 早已存在（Alice Chen），登录触发服务端频率限制
  `登录过于频繁，请稍后再试`，因此本轮用 Bob/Carol 两个字母分组。
- **截图**：`docs/screenshots/render-r20/contacts-list.png`（B/C 分组 + 右侧 A–Z 索引条）、
  `notification-settings.png`。

### 20.2 联系人四项：设备实测（替换 19.2 的「环境阻塞」）

| 项 | 目标 | 设备 px（uiautomator） | 换算 dp | 判定 |
| --- | --- | --- | --- | --- |
| 联系人行高 | 56dp | 148（Bob `[42,1183][943,1331]`；Carol `[42,1478][943,1626]`） | 56.38 | 一致（取整 +0.38） |
| 联系人头像 | 44dp | 116（`[79,1199][194,1314]`，Carol 同值） | 44.19 | 一致 |
| 头像左缘 | 14dp | 79 − 卡片左缘 42 = **37** | 14.10 | 一致 |
| 字母分组条字号 | 22sp Bold | 文本盒 68px 高（`[53,1076][90,1144]`） | 25.90 | 间接一致，见下 |
| 字母分组条段高 | 56dp | 相邻分组标题文本盒顶距：B 1076 → C 1371 = **295** | 112.38 | 一致（= 56 + 56.38） |
| 联系人姓名 | 15sp / 20sp | 文本盒 47px（`[232,1214][414,1261]`） | 17.90 | 间接一致，见下 |

**字号的口径（uiautomator 不暴露 font size）**：用同一屏内文字盒高度的比值反推。

- 分组标题盒 68px / 姓名盒 47px = **1.447**，目标 22/15 = **1.467**，差 1.4%；
- 姓名盒 47px / 副标题盒 40px = **1.175**，目标 15/13 = **1.154**，差 1.8%。

两个比值都落在同一渲染管线的字形盒比例内，且 22sp 的 `lineHeight` 是 28sp
（`ContactsTypography.kt`），56dp 段高又由 B→C 的 295px 精确闭合（112.38 ≈ 56 + 56.38）。
因此判「间接一致」，不声称 uiautomator 读到了字号。

**右侧 A–Z 索引条不是「字母分组条」**：它是 `ContactsAlphabetScroller.kt` 的快速定位条
（10sp），26 个字母在 136..bottom−88dp 的区间内 `SpaceEvenly`，段高随屏高变化；
表里的 22sp / 56dp 指的是 `ContactsLetterHeader`（`ContactsMainContent.kt:316`）。

### 20.3 通知设置页行高实测（第 2 项，零落地）

**设备实测**（uiautomator 可点击行边界，`px ÷ 2.625`）：

| 形态 | 行 | px | dp |
| --- | --- | --- | --- |
| 带开关 + 单行副标题 | Message sounds / Vibration | 188（`[42,1016][1038,1204]`、`[42,1204][1038,1392]`） | 71.62 |
| 带开关 + 双行副标题 | Allow message notifications / Notification previews | 241（`[42,733][1038,974]`） | 91.81 |
| 32dp 图标 + 双行副标题 | Message channel / Send test notification | 244 / 241 | 92.95 / 91.81 |
| 32dp 图标 + 单行副标题 | Call ringtone / Group ringtone | 188 | 71.62 |
| 单行无副标题 | 本页无此形态 | — | — |

**Robolectric**（第 20 轮当时用 `w411dp-h891dp-xxhdpi` + 默认 LEGACY 图形模式）：
单行 52.00dp、带副标题 57.33dp、带开关 57.33dp、仅 value 52.00dp、
32dp 图标行 62.00dp（图标块 32dp、开关 64×28dp）。
> **第 22 轮更正**：LEGACY 图形模式不做字体度量，这批 JVM 数字里凡由文本撑开的行
> （57.33 / 62）都是退化值；NATIVE/420dpi 重测为 71.62 / 91.81 / 61.71dp。
> 下面的「为什么不落地」结论（不压 50/64dp）不变，且现在有真实设备值支撑。

**为什么不落地**：

1. TG `TextSettingsCell.java:124` 的单行 50dp 有依据，但通知页 11 个可点击行**全部带副标题**，
   50dp 类在本页没有实例；`SettingsItem`（设置首页）已经在 `subtitle == null` 时压 50dp，
   本轮不需要重复改。
2. 两行行（带副标题 / 带开关）在设备上的内容高度是 **41.9dp**（标题盒 19.8 + 间距 4.2 +
   副标题盒 17.9），Mochi `MochiListDefaults.RowVerticalPadding` 上下各 **15dp**，
   自然高 71.9dp。TG `TextCheckCell.java:57/153` 的 64dp 只留 34dp 给内容，
   强压会裁掉底部 **7.9dp**，违反「不裁切」，所以不压。
3. 32dp 图标行按要求不动（它们的内容更高，且图标块与 TG 设置页 28dp 的差异属于另一组）。

**守卫**：`SettingsSecondaryRowGeometryTest` 的 `notification page keeps natural row heights`
当初钉住的是 52 / 57.33 / 57.33 / 62；**第 22 轮已重钉为 71.619 / 91.810 / 71.619**
（NATIVE/420dpi），若有人把行强压到 50/64，测试变红。
这一项因此是**测量 + 决策 + 守卫**，没有生产代码 diff。

### 20.4 G 组：媒体中心 / 全屏查看（第 21 轮已按参考源码补实值）

> 第 20 轮把本组全部记成「未定位」，原因是「worktree 没有 `reference/Telegram`」。
> 第 21 轮确认参考源码在 worktree 之外（`/Users/xalor/Documents/Maodouchat/reference/Telegram/`），
> 已按绝对路径逐行回读 `ui/Components/MediaActivity.java`、`ui/PhotoViewer.java`、
> `ui/ActionBar/ActionBar.java`、`ui/Components/SharedMediaLayout.java`、
> `messenger/SharedConfig.java` 并补上实值。下表里标「第 21 轮改」的是本轮落地的项。

| 项 | TG 值 / 行号 | MD 现值 | MD 源文件:行号 | 判定 |
| --- | --- | --- | --- | --- |
| 媒体中心顶栏高度 | `ActionBar.getCurrentActionBarHeight()`：竖屏 56dp、横屏 48dp、平板 58dp（TG:`ui/ActionBar/ActionBar.java:2124`–TG:`ui/ActionBar/ActionBar.java:2133`） | 56dp（第 21 轮改，由 M3 默认 64dp 收到令牌 `Size.topBarCollapsedHeight`） | MD:`ui/screen/chatdetail/MediaCenterTopBar.kt:49`、MD:`ui/theme/MaodouDesign.kt:158` | 一致（竖屏） |
| 顶栏返回键触摸位 | 54×54dp（`LayoutHelper.createFrame(54, 54, ...)`，TG:`ui/ActionBar/ActionBar.java:399`） | 48dp（M3 `IconButton` 默认） | MD:`ui/screen/chatdetail/MediaCenterTopBar.kt:44`–MD:`ui/screen/chatdetail/MediaCenterTopBar.kt:47` | 轻微（−6dp，未落地） |
| 分类标签栏高度 | 50dp（`LayoutHelper.createFrame(WRAP_CONTENT, 50, ...)`，TG:`ui/Components/SharedMediaLayout.java:3555`；上下内边距 `dp(7)`，TG:`ui/Components/SharedMediaLayout.java:3549`） | 48dp（M3 `PrimaryTabRow` 默认） | MD:`ui/screen/chatdetail/MediaCenterTopBar.kt:52` | 轻微（−2dp，未落地） |
| 分类数 | 未定位（TG 的 media 页签集合由 `MediaActivity` 的 `mediaPages` 数组决定，本轮未逐项核对） | 4（MEDIA / FILES / VOICE / LINKS） | MD:`ui/screen/chatdetail/MediaCenterCategoryContent.kt:141`–MD:`ui/screen/chatdetail/MediaCenterCategoryContent.kt:156` | 未定位 |
| 网格列宽策略 | 默认 3 列（`SharedConfig.mediaColumnsCount = 3`，TG:`messenger/SharedConfig.java:349`、TG:`messenger/SharedConfig.java:666`；写入 `SharedMediaLayout.mediaColumnsCount[]`，TG:`ui/Components/SharedMediaLayout.java:808`、TG:`ui/Components/SharedMediaLayout.java:1733`） | 3 列（第 21 轮改：`GridCells.Fixed(3)` 替代 `Adaptive(112.dp)`；旧实现在 411dp 上也是 3 列，但平板会变成 4–6 列） | MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:69`、MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:148` | 一致 |
| 网格横/纵间距 | 2dp（`outRect.top = dp(2)`、`outRect.right = ... : dp(2)`，TG:`ui/Components/SharedMediaLayout.java:2920`、TG:`ui/Components/SharedMediaLayout.java:2924`） | 3dp（`Spacing.dense`） | MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:70`–MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:71` | 轻微（+1dp，未落地） |
| 网格外边距 | 未定位（TG 的网格容器内边距在 `SharedMediaLayout` 的分页布局里，本轮未找到单一常量） | 3dp | MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:72` | 未定位 |
| 网格单元比例 | 未定位（TG 的 media 单元按行高动态计算，无固定 `aspectRatio`） | 1:1 | MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:81` | 未定位 |
| 视频角标 | 未定位（TG 的播放角标是 `SharedMediaLayout` 里按 `Theme.chat_mediaIcon` 绘制的 drawable，无 dp 常量） | 34dp（`Size.listRowIcon`） | MD:`ui/screen/chatdetail/MediaCenterContentGrid.kt:117`、MD:`ui/theme/MaodouDesign.kt:235` | 未定位 |
| 全屏查看器容器 | 全屏 `PhotoViewer` Fragment（TG:`ui/PhotoViewer.java:7934`） | 全屏 `Dialog`、黑底、`usePlatformDefaultWidth = false` | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:71`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:77` | 结构差异 |
| 全屏关闭键 | 54×54dp 触摸框（ActionBar 返回键同一帧，TG:`ui/ActionBar/ActionBar.java:399`） | 54dp（第 21 轮改，由 48dp `IconButton` 收到 `Size.navIconTarget`；图标仍 32dp） | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:96`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:104`、MD:`ui/theme/MaodouDesign.kt:162` | 一致 |
| 全屏底栏 | `bottomLayout` 是 **48dp 背景条**（`LayoutHelper.createFrame(MATCH_PARENT, 48, ...)`，TG:`ui/PhotoViewer.java:6075`；同文件 `:3168` 也按 48dp 计入 inset），其上叠 caption 编辑行与视频控制条；底栏总高随 caption/键盘变化，无单一固定值 | 全宽、黑 45% 透明、左右 12dp / 上下 10dp；不固定高（内容自然高） | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:109`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:170` | 结构差异（背景条 48dp 可对照，内容高不固定） |
| 全屏提示行 | TG 无常驻提示行；最接近的是 `UndoView` 浮动提示：左右 8dp、下 8dp（`LayoutHelper.createFrame(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM, 8, 0, 8, 8)`，TG:`ui/PhotoViewer.java:7983`），不是底栏的一行 | `labelSmall`（12sp），白色 70% | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:184`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:188` | 结构差异（MD 自有操作提示） |
| 全屏操作键 | 保存/分享在 `ActionBar` 菜单里，菜单项 48×48dp：`ActionBarMenu.addItem` 默认 `dp(48)`（TG:`ui/ActionBar/ActionBarMenu.java:75`、`:95`），`ActionBarMenuItem` 的子项也是 48dp（TG:`ui/ActionBar/ActionBarMenuItem.java:592`、`:678`、`:710`、`:735`）；caption 发送键另为 48×48（TG:`ui/Components/PhotoViewerCaptionEnterView.java:384`） | Save / Share 两个 `TextButton`，间距 20dp；第 23 轮把两键的最小触摸高收到 48dp（`Size.minTouchTarget`） | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:195`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:210` | 结构差异（48dp 触摸高已对齐） |
| 页码指示 | 40×40dp `CounterView`，右上，top 68（旋转 90/270 时 58）、right 64（TG:`ui/PhotoViewer.java:7935`） | **无**（单条查看，不显示 1/N） | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt`（全文无 pager/页码） | 结构差异 |
| 左右滑动切换 | 横向 pager + `PageViewer`（TG:`ui/PhotoViewer.java` 全文） | **无**；仅双指缩放 + 单击关闭 | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:88`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:101` | 结构差异 |
| 视频底栏 | 视频控制条 48dp（`LayoutHelper.createFrame(MATCH_PARENT, 48, ...)`，TG:`ui/PhotoViewer.java:9657`）；底栏背景条同为 48dp（`:6075`），但 caption 行不固定高 | 只有 1 个 Save `TextButton`，上下 10dp；第 23 轮最小触摸高 48dp | MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:320`–MD:`ui/screen/chatdetail/ChatDetailFullscreenMedia.kt:341` | 结构差异（控制条 48dp 可对照） |

**读表注意**：MD 的全屏查看是「一条消息一个 Dialog」，没有 Telegram `PhotoViewer` 的
横向 pager / 页码 / 顶栏标题；这几行是**结构差异**，不是尺寸差。

## 第 21 轮（2026-12-08）：G 组按参考源码补实值 + 媒体中心两处几何

### 21.1 参考源码位置

第 20 轮把 G 组 17 行全记成「未定位」，理由是 worktree 里没有 `reference/Telegram`。
实际上参考源码一直在 worktree 之外：`/Users/xalor/Documents/Maodouchat/reference/Telegram/`，
且 `MediaActivity.java` 在 `ui/Components/` 下、不在 `ui/` 下。本轮已在开头「阅读口径」补上这条，
避免后续轮次再按 worktree 找不到就放弃。

### 21.2 本轮落地（两项，一个 commit）

| 项 | 改前 | 改后 | TG 依据 | 守卫 |
| --- | --- | --- | --- | --- |
| 媒体中心顶栏高度 | M3 `TopAppBar` 默认 64dp | 56dp（`Size.topBarCollapsedHeight`），顶栏抽成 `MediaCenterTopBar.kt` | `ui/ActionBar/ActionBar.java:2124`–`:2133`（竖屏 56） | `MediaCenterGeometryTest`：量顶栏高度 56dp；把 `expandedHeight` 删掉实测红（64dp） |
| 媒体网格列数 | `GridCells.Adaptive(112.dp)`（411dp 上 3 列，平板会变 4–6 列） | `GridCells.Fixed(3)` | `messenger/SharedConfig.java:349`、`:666` 默认 3；`ui/Components/SharedMediaLayout.java:808`、`:1733`、`:7191` | `MediaCenterGeometryTest`：800dp 宽 3 列、每格 ≈262.67dp；回退 Adaptive 后列数变化即红 |
| 全屏关闭键触摸位 | 48dp（M3 `IconButton` 默认） | 54dp（`Size.navIconTarget`），图片/视频两处都改 | `ui/ActionBar/ActionBar.java:399` 的 `createFrame(54, 54, ...)` | 由 `MediaCenterGeometryTest` 的顶栏断言覆盖同一令牌；触摸位本身 uiautomator 不暴露 |

棘轮同步收紧（只降）：`MediaCenterScreen.kt` 303→277 行（`ClientArchitectureTest` 两张表），
`ChatDetailTokenLiteralRatchetTest` 22→21（`Adaptive(112.dp)` 移除后少一个字面量）。

### 21.3 核实但未改

- **顶栏返回键 48dp vs TG 54dp**：M3 `IconButton` 默认 48dp；改成 54dp 需要自定义可点击容器，
  属于交互尺寸调整而非纯几何，记 `轻微` 留待单独一轮。
- **分类标签栏 48dp vs TG 50dp**：差 2dp，且 `PrimaryTabRow` 高度由内部规范决定；
  压到 50dp 会与其它页签栏不一致，记 `轻微`。
- **网格间距 3dp vs TG 2dp**：差 1dp，改了会让现有 `MediaCenterGeometryTest` 的列宽期望
  从 262.67dp 变成 265.33dp；本轮按「有依据但收益低于风险」保留 3dp，记 `轻微`。
- **页码 / 左右滑动 / 底栏结构**：MD 是「一条消息一个 Dialog」，没有 pager 与 `CounterView`，
  属结构差异，已在 20.4 表内标注，不做。

## 第 22 轮（2026-12-09）：Robolectric 与设备 14dp 行高差的根因

### 22.1 结论（选项 A：Robolectric 可信，但必须用对模式）

第 20 轮记录的「同一通知行设备 71.62dp vs Robolectric 57.33dp」**不是取整误差，也不是
测试写法少加了 modifier**。根因只有一条：

> **Robolectric 默认的 LEGACY 图形模式不做真实字体度量。**
> `Paint.fontMetrics` 全为 0，`Paint.measureText()` 与 `textSize` 完全无关
> （14sp、16sp、20sp、42sp、52sp 全部返回同一宽度），Compose 因此把任意文本节点
> 排成**恒定 35px 高、约 5px 宽**的退化盒。

所以 57.33dp 的构成是：`2 × 35px ÷ 3.0(=xxhdpi) ≈ 23.33dp` 文本 + `4dp` 副标题间距 +
`30dp` Mochi 上下内边距（15dp×2）= 57.33dp。文本盒本身的像素高度恒为 35px，
**与字号、字体缩放无关**；换算成 dp 只随 density 变（420dpi 下同一行是 60.57dp）。

`@GraphicsMode(NATIVE)` + 设备同密度 `420dpi`（2.625）走真实 Skia 字体度量，英文文案
逐层复现设备 uiautomator 值：

| 层 | 设备 px（÷2.625） | 设备 dp | NATIVE/420dpi JVM | 差 |
| --- | --- | --- | --- | --- |
| 外层行（16dp padding + Mochi 行） | 188（`[42,1016][1038,1204]`） | 71.62 | **71.61905** | −0.001 |
| 标题 `Text` | 52（`[84,1055][423,1107]`） | 19.81 | **19.809525** | −0.001 |
| 副标题 `Text` | 47（`[84,1118][786,1165]`） | 17.90 | **17.904762** | +0.005 |

同一 NATIVE/420dpi 口径下，其余设置行形态也逐项对上设备：

| 形态 | 设备 px | 设备 dp | NATIVE/420dpi JVM |
| --- | --- | --- | --- |
| 单行无副标题（`MaodouListRow`，未加 `height`） | 137（`[42,1934][1038,2071]`，账号安全页；旧构建，该路径第 19 轮未改） | 52.19 | 52.190475 |
| 单行 + value（`chevron=false`） | 137 | 52.19 | 52.190460 |
| 带开关 + 单行副标题 | 188 | 71.62 | 71.61905 |
| 带开关 + 双行副标题 | 241（`[42,733][1038,974]`） | 91.81 | 91.809525 |
| 32dp 图标 + 单行副标题 | 188 | 71.62 | 71.61905 |
| 32dp 图标 + 双行副标题 | 241 | 91.81 | 91.809525 |
| 账号安全 `InfoRow`（`Modifier.height(50dp)`） | 未复核，见 22.4 | — | 49.904755 |

### 22.2 逐条排除（每条都有配置证据）

**(1) 密度 / 字体：不是「xxhdpi 3.0 vs 420dpi 2.625」本身。**
LEGACY 模式换密度也不对：`420dpi` 下同一行是 60.57143dp，`xxhdpi` 下是 57.333dp，
差值只是 35px 文本盒按不同 density 换算的结果，**文本盒的像素高度始终是 35px**。
NATIVE 模式换到 xxhdpi（3.0）同样能出正确答案：在 `MaterialTheme` 下直接量
`16sp/22sp` 的 `Text` 是 19.0dp、`14sp/20sp` 是 16.33dp，与 16sp+22sp lineHeight
在 3.0 密度下的应有值一致。所以 3.0 不是问题，LEGACY 才是。第 22 轮把守卫统一到
`420dpi`，只是为了与设备口径一致。

**(2) `TextUnit` → `Paragraph` 换算退化：已证实，是根因。**
Robolectric LEGACY 下 `Paint` 的实测值：

| `Paint.textSize` | `fontMetrics.ascent/descent` | `measureText("Message sounds")` | `measureText("消息提示音")` |
| --- | --- | --- | --- |
| 14sp | 0 / 0 | 14 | 5 |
| 16sp | 0 / 0 | 14 | 5 |
| 20sp | 0 / 0 | 14 | 5 |
| 42sp | 0 / 0 | 14 | 5 |
| 52sp | 0 / 0 | 14 | 5 |

NATIVE 下同一组尺寸给出 16.4 / 18.75 / 60.9 的字体盒高和 105 / 120 / 396 的宽度。
`SettingsRowTextMetricsDiagnosticTest` 把这两组行为都钉成了回归守卫。

**(3) 字体缩放：设备是 1.0，Robolectric 默认也是 1.0，两边一致。**
`emulator-5558` 的 `settings get system font_scale` = `1.0`，`am get-config` 的 `fontScale=1.0`；
Robolectric 的 `LocalDensity.fontScale` 实测也是 `1.0`。在 LEGACY 下把
`@Config(fontScale=1.3f)` 传进去，行高仍是 57.33dp（文本盒不变），进一步证明缩放根本不参与；
NATIVE 下 1.3 则线性放大到 93.71dp，行为正常。**字体缩放不是 14dp 的来源。**

**(4) 行高约束：不是「设备撑到最小高、JVM 是自然高」。**
Mochi 的 `RowMinHeight` 是 52dp。NATIVE 下英文单行副标题内容是 71.62dp，
本来就高于 52dp，`RowMinHeight` 不参与；设备 188px = 71.62dp 也高于 52dp 最小高。
真正的差异是**文本盒高 35px vs 真实字体盒**，不是最小高触发与否。

**(5) 密度无关的 padding：不是来源。**
Mochi `RowVerticalPadding = 15dp`（`MochiListDefaults` 字节码实测，`bipush 15`），
上下合计 30dp，设备与 JVM 都是 30dp；副标题间距 `SupportingTextGap = 4dp` 两边一致。
57.33 与 71.62 的差 = `(71.62 − 30 − 4) − 35/3.0 = 37.62 − 11.67 = 25.95`，
也就是「两行真实文本盒」与「两行 35px 退化盒」的差，**全部来自文本**。

### 22.3 结论落地：测试配置修正（零生产代码改动）

- `SettingsSecondaryRowGeometryTest` 改为 `@GraphicsMode(NATIVE)` + `420dpi`，
  并把通知页三类行的锚点从 57.33 / 62 改成设备值 **71.619 / 91.810 / 71.619**；
  原来 `≤64dp` 的上限与设备 71.62 / 91.81dp 直接冲突，已改成
  钉死设备值 71.619（单行副标题行）/ 91.810（双行副标题行），±0.2dp，
  比旧的「≤64dp」上限**更窄**，并在注释里写明了撤回原因。
- `SettingsRowTextMetricsDiagnosticTest` 新增 5 条守卫：NATIVE `Paint` 随字号放大、
  LEGACY `Paint` 与字号无关且 `fontMetrics` 全 0、英文通知行 71.61905dp、
  LEGACY 行随密度退化（420dpi 60.571dp / xxhdpi 57.333dp）、Mochi 行内常量（52 / 15 / 4dp）。
- 联系人 / 通话记录 / 会话列表三条已有设备实测的守卫，在 NATIVE/420dpi 下**原断言全部不变通过**
  （56 / 44 / 14、56 / 44 / 72 / 48、74 / 56 / 11），说明它们不是 LEGACY 的假一致。

**生产代码零改动**：没有改任何 padding / 字号 / 行高去「凑」57.33 或 71.62。

### 22.4 第 17–20 轮「一致」结论分级

**A 级：有设备实测（uiautomator，`emulator-5556`，1080×2424 / 420dpi，px ÷ 2.625）**

| 项 | 值 | 设备证据 | 本轮 NATIVE/420dpi 复核 |
| --- | --- | --- | --- |
| 会话行高 | 74dp | 195px = 74.29dp（第 14 轮） | 74dp 断言通过 |
| 会话头像 | 56dp | 147px = 56.00dp | 56dp 断言通过 |
| 会话头像左缘 | 11dp | 29px = 11.05dp | 11dp 断言通过 |
| 通话记录行高 | 56dp | 148px = 56.38dp（第 17 轮） | 56dp 断言通过 |
| 通话记录头像 / 左缘 / 文本列 | 44 / 14 / 72dp | 116px / 37px / 190px | 44 / 14 / 72dp 断言通过 |
| 通话记录回拨键 | 48dp 触摸位 / 24dp 图标 | 可见图标 63px = 24dp；48dp 触摸位 uiautomator 不暴露 | 48 / 24dp 断言通过，触摸位仍**存疑** |
| 联系人行高 / 头像 / 头像左缘 | 56 / 44 / 14dp | 148px / 116px / 37px（第 20 轮复验） | 56 / 44 / 14dp 断言通过 |
| 联系人字母分组条字号 | 22sp | 文本盒 68px，与姓名盒比值 1.447 ≈ 22/15 | 间接一致，uiautomator 不读字号 |
| 联系人字母分组条段高 | 56dp | 相邻标题 B 1076 → C 1371 = 295px = 112.38dp = 56 + 56.38 | NATIVE/420dpi 实测 56.0dp（第 22 轮补测） |
| 联系人姓名字号 | 15sp | 文本盒 47px，比值 1.175 ≈ 15/13 | 间接一致 |
| 通知页行高 | 71.62 / 91.81dp | 188 / 241px（第 20 轮 `emulator-5556`，本轮 `emulator-5558` 复测同值） | **71.619 / 91.810dp 断言通过（新锚）** |

**B 级：只有 JVM 锚点（`jvm-anchor`，不得声称与设备一致）**

| 项 | JVM 值 | 状态 |
| --- | --- | --- |
| 账号安全 `InfoRow` | 50dp | **第 23 轮已升级为 A 级设备实测**：`emulator-5556`（1080×2424 / 420dpi）装本轮 HEAD 的 debug APK（`lastUpdateTime=2026-12-12 15:18:25`），账号安全页三行 `Maodouchat ID` / `Nickname` / `Status` 的容器为 `[42,1064][1038,1195]`、`[42,1195][1038,1326]`、`[42,1326][1038,1457]`（滚动前为 `[42,1051]…[1038,1182]` 等），每行 131px ÷ 2.625 = **49.904761dp**。与 50dp 一致（−0.10dp，来自 1080/420 的取整）；不是行内元素撑高 |
| 通知页 71.62 / 91.81dp | 71.619 / 91.810 | 第 20 轮已有 `emulator-5556` uiautomator 实测（188 / 241px），属 A 级；本轮 NATIVE 锚点逐项复现，并用 `5558` 同一屏复测到相同 188 / 241px |

**读法**：A 级才能写「与设备一致」；B 级只能写「JVM 锚点」，并且必须在
测试名/注释里带 `jvm-anchor`。从第 22 轮起，任何依赖文本行高的几何断言如果不加
`@GraphicsMode(NATIVE)` + 设备 dpi，就视为**无效测量**，不得作为 parity 证据。

**第 20 轮「通知页 57.33 / 62dp」的最终判定**：

- 57.33dp 是 LEGACY 退化值（`2×35px÷3.0 + 34dp`），**不是设备值**，旧文档已全部替换为 71.62 / 91.81dp；
- 62dp 对应 `MaodouListRow`（32dp 图标、无副标题的旧量法）。NATIVE/420dpi 下同一条
  `withIcon` 行（含 32dp 图标块、无副标题）实测 **61.71dp**，与其自然值 61.71dp 一致，
  但**设备侧没有单独量过这一形态**，所以它只能算 `jvm-anchor`，不写成设备一致。

### 22.5 第 3 项：设备复核（第 22 轮未完成，第 23 轮已完成）

- `emulator-5556` **未能启动**：本机只有 `test` 这一个 AVD，而共享的 `emulator-5558`
  已以非只读方式占用该 AVD；按 `-read-only` 启动 5556 仍被拒绝
  （`Another emulator instance is running...`）。不能碰 5558，所以 5556 自起失败。
- 退而用只读的 `emulator-5558`（同一 AVD、同一 420dpi、`font_scale=1.0`）复核了
  通知页同屏：Message sounds / Vibration 仍是 188px = 71.62dp，与第 20 轮一致；
  账号安全页的行是 137px = 52.19dp，但该 APK 早于 50dp 提交，**不能作为 50dp 的复核证据**。
- 因此第 19 轮的账号安全 `InfoRow` 50dp **仍记为「未复核 / jvm-anchor」**，不写成设备一致。

**第 23 轮补记（2026-12-12）**：本轮 `adb devices` 为空、`emulator-5558` 未运行，
于是按任务指定用 `launchctl submit` 起 `emulator-5556`（AVD `test`）。
`assembleDebug` 后 `install -r`，`dumpsys package com.maodouchat` 的
`lastUpdateTime=2026-12-12 15:18:25` 晚于第 19 轮 50dp 提交（2026-12-08 14:28），
证明装的是本轮 HEAD 而非 08:17 的旧包。`wm size` 1080×2424、`wm density` 420（2.625）、
`font_scale=1.0`；`uiautomator dump` 后账号安全页三行信息行的容器高度都是 **131px = 49.90dp**。
随后代码再改（全屏底栏守卫）并二次安装，`lastUpdateTime` 更新为 `2026-12-12 15:18:25`，
重进账号安全页再量：滚动前三行 `[42,1064][1038,1195]`、`[42,1195][1038,1326]`、
`[42,1326][1038,1457]`，滚动后 `[42,1051][1038,1182]` 等同为 131px，结论不变。
与 TG `TextSettingsCell.java:124` 的 `dp(50) + needDivider` 一致（−0.10dp 是像素取整，
与 JVM NATIVE/420dpi 的 49.904755 相同）。

**与参考源码的一处冲突（已按源码为准）**：TG `TextCheckCell.onMeasure`
（`ui/Cells/TextCheckCell.java:150`–`:156`）在非多行模式下用
`MeasureSpec.EXACTLY` 硬压 `dp(64)`，而 Maodou 的 title+subtitle 自然高是 71.62 / 91.81dp。
旧表把 57.33dp 写成「低于 64dp 上限」，是拿 LEGACY 退化值去比 TG 的硬压值；
第 22 轮已改成「MD 自然高 +7.62 / +27.81dp，保持自适应，不硬压」。

## 第 23 轮（2026-12-12）：账号安全 InfoRow 设备复核 + G 组底栏/操作键补测

### 23.1 设备复核：账号安全 `InfoRow` 50dp（A 级）

| 项 | 设备证据 | 换算 | 判定 |
| --- | --- | --- | --- |
| 账号安全 `Maodouchat ID` 行 | `[42,1064][1038,1195]`（滚动前 `[42,1051][1038,1182]`） | 131px ÷ 2.625 = **49.904761dp** | 与 50dp 一致（−0.10dp） |
| 账号安全 `Nickname` 行 | `[42,1195][1038,1326]` | 131px = **49.904761dp** | 与 50dp 一致（−0.10dp） |
| 账号安全 `Status` 行 | `[42,1326][1038,1457]` | 131px = **49.904761dp** | 与 50dp 一致（−0.10dp） |

设备：`emulator-5556`，AVD `test`，`wm size` 1080×2424，`wm density` 420（density 2.625），
`font_scale=1.0`。APK 为本轮 HEAD 构建：`dumpsys package com.maodouchat` 的
`lastUpdateTime=2026-12-12 15:18:25`（第 22 轮记录的旧包是 `2026-12-08 08:17:45`；
首次安装本轮包时为 `15:03:46`，随后二次安装更新为 `15:18:25`）。
三行都是 `InfoRow` 的 `Modifier.height(MaodouDesign.Size.listRowMinHeight)`（50dp）；
行内文本盒 58px，未撑破 131px 容器。结论：**50dp 生效，不是行内元素撑高**。

### 23.2 G 组补测：能补的底栏/操作键常量

| 项 | 补到的 TG 实值 | 判读 |
| --- | --- | --- |
| 全屏底栏背景条 | 48dp（`PhotoViewer.java:6075` 的 `createFrame(MATCH_PARENT, 48, ...)`；`:3168` 也按 48dp 计 inset） | 只能对照“背景条”，不是底栏总高；caption 行与键盘联动，总高仍不固定 |
| 视频控制条 | 48dp（`PhotoViewer.java:9657`） | 与 MD 视频底栏的 Save 键 48dp 触摸高可对照；整条视频控制条 MD 未做 |
| caption 发送键 | 48×48（`PhotoViewerCaptionEnterView.java:384` 的 `createLinear(48, 48, ...)`） | 第 23 轮落地：MD 全屏保存/分享/视频保存键最小触摸高均收到 48dp |
| ActionBar 菜单项 | 48×48（`ActionBarMenu.java:75`、`:95` 默认 `dp(48)`；`ActionBarMenuItem.java:592`、`:678`、`:710`、`:735` 子项 48dp） | TG 的保存/分享在菜单里；MD 是底栏两个按钮，结构不同但触摸高已对齐 |
| caption 编辑框 | 字号 18dp（`PhotoViewerCaptionEnterView.java:239`）、内边距上 11 / 下 12（`:241`）、emoji 键 48×48（`:154`） | MD 全屏没有 caption 编辑，不落地；记作 TG 侧结构 |
| 全屏提示 | 非常驻行；`UndoView` 浮动提示左右 8 / 下 8（`PhotoViewer.java:7983`） | MD 的“双指缩放”提示是自有文案，不是 TG 对应物；保留结构差异 |

**仍无法补实的项及找过的文件**：

- 全屏底栏总高：`PhotoViewer.java` 里 `bottomLayout` 是背景条（`:6075`），`captionEditContainer`（`:7444`–`:7445`）与 `captionEdit`（`:6901`）都走 `MATCH_PARENT` + 键盘偏移，没有单一高度常量；`PhotoViewerCaptionEnterView.java` 只在异常分支硬编码 `dp(51)`（`:183`），正常路径无固定高。
- 全屏提示行：`PhotoViewer.java` 无“常驻提示行”组件；`hintView`（`:7980`–`:7983`）是 `UndoView`，只在操作后短暂出现。
- 页码/左右滑动：`PhotoViewer.java:7935` 的 `CounterView` 40×40 已记；MD 单条 Dialog 无 pager，属结构差异。
- 网格外边距/单元比例/视频角标：`SharedMediaLayout.java` 的 `getItemOffsets`（`:2920`–`:2924`）只给 2dp 间距；外边距与单元比例由列宽/行高动态算出，仍无单一常量。

### 23.3 本轮落地与守卫

| 项 | 改前 | 改后 | TG 依据 | 守卫 |
| --- | --- | --- | --- | --- |
| 全屏图片保存/分享键 | M3 `TextButton` 默认最小高 40dp | `heightIn(min = Size.minTouchTarget)` = 48dp | `ui/Components/PhotoViewerCaptionEnterView.java:384` 的 `createLinear(48, 48, ...)` | `FullscreenViewerGeometryTest` 断言两键都是 48dp；删掉 `heightIn` 后实测红（`AssertionError at FullscreenViewerGeometryTest.kt:47`），恢复后绿 |
| 全屏视频保存键 | 同上（默认 40dp） | 48dp | 同上 | `FullscreenViewerGeometryTest` 单独渲染 `FullscreenVideoActionBar` 并断言 48dp；删掉 `heightIn` 后实测红，恢复后绿 |

底栏总高没有改成固定 48dp：TG 的 48dp 只是背景条，caption 编辑行会把它撑高；
MD 底栏是“提示 + 按钮”的自然高，硬压会裁内容。该差异保留并写进 20.4 表。

**未改的历史数字**：21.x 与 22.x 小节里已有的行号、测量值、判定均未改动；
本节只追加第 23 轮的新证据。
