package com.maodouchat.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Maodouchat unified Material 3 + Liquid Glass design system tokens.
 * Single source of truth for spacing, radii, component heights, typography, and motion timing.
 */
object MaodouDesign {

    object Spacing {
        /** 0dp 零间距：用于显式关闭间距或条件缩进。 */
        val none: Dp = 0.dp
        /** 1dp 极细间距：角标、评论徽标与紧凑可点击行上下留白。 */
        val xxxs: Dp = 1.dp
        val xxs: Dp = 2.dp
        /** 3dp 密集堆叠：设置行内标题与副标题之间的细间距。来源：settings 4 个文件的 spacedBy。 */
        val dense: Dp = 3.dp
        val xs: Dp = 4.dp
        /** 5dp 细分隔：explore 评论操作区图标与文本之间的横向间隙。来源：ui/screen/explore/ExplorePostCards.kt 1 处。 */
        val iconGap: Dp = 5.dp
        /** 6dp 细间距：图标与文字、chip 之间的小间隙。来源：chatlist/chatdetail 中 8+ 个文件的 spacedBy/padding。 */
        val tight: Dp = 6.dp
        val sm: Dp = 8.dp
        /** 10dp 紧凑间距：列表块内 padding 与纵向堆叠。来源：chatlist 中 9 个文件的 padding/spacedBy。 */
        val compact: Dp = 10.dp
        /** 5dp 密集行内间距：聊天时间线、操作行、进度条与列表细槽。 */
        val hairline: Dp = 5.dp
        val md: Dp = 12.dp
        /** 14dp 行内槽：列表行左右内边距、头像/图标与文本之间的间距。来源：chatlist 6 个文件。 */
        val rowGutter: Dp = 14.dp
        /** 13dp 内容行垂直内边距：媒体中心文件与网页结果行。 */
        val contentRow: Dp = 13.dp
        /** 7dp 细分隔间隙：在线指示与分组概览副标题。 */
        val micro: Dp = 7.dp
        /** 1dp 气泡徽标纵向内边距：群身份徽标与已读计数徽标。来源：统一气泡 2 处。 */
        val bubbleBadgeInset: Dp = 1.dp
        /** 18dp 审计内容块纵向内边距：AI 隐私审计列表的加载、空态与搜索空态。来源：ui/screen/settings/SettingsAiPrivacy.kt 3 处 padding。 */
        val auditContentVertical: Dp = 18.dp
        val halfDp: Dp = 0.5.dp
        val lg: Dp = 16.dp
        val xl: Dp = 24.dp
        val xxl: Dp = 32.dp

        val screenHorizontal: Dp = 16.dp
        /** 76dp 联系人行分隔线起点：行左 16 + 头像 48 + 间距 12。来源：contacts 1 处 HorizontalDivider。 */
        val chatRowDividerStart: Dp = 76.dp
        /** 11dp 会话行左内边距：TG `ui/Cells/DialogCell.java:170` 的 `avatarStart`。 */
        val chatRowStart: Dp = 11.dp
        /** 15dp 会话行右内边距：与 TG 时间戳右缘 `dp(15)` 对齐（`DialogCell.java:2270`）。 */
        val chatRowEnd: Dp = 15.dp
        /** 7dp 会话行上下留白：70dp 行高 − 56dp 头像。 */
        val chatListRowVertical: Dp = 7.dp
        /** 8dp 分组标题上留白：吸顶玻璃条与上一组的间距。 */
        val chatListSectionTop: Dp = 8.dp
        /** 4dp 分组标题下留白：玻璃条与首行的间距。 */
        val chatListSectionBottom: Dp = 4.dp
        /** 16dp 会话头像与文本列间距：表 1 A 组目标值。 */
        val chatAvatarGap: Dp = 16.dp
        /** 83dp 会话行分隔线起点：`chatRowStart` 11 + 头像 56 + `chatAvatarGap` 16。 */
        val chatListDividerStart: Dp = 83.dp
        /** 20dp 会话列表 FAB 右边距：表 1 A 组目标值（M3 Scaffold 默认 16dp，运行时左移 4dp）。 */
        val chatFabEndInset: Dp = 20.dp
        /** 14dp 会话列表 FAB 下边距：表 1 A 组目标值（M3 Scaffold 默认 16dp，运行时下移 2dp）。 */
        val chatFabBottomInset: Dp = 14.dp
        val sectionGap: Dp = 20.dp
        /** 84dp 底部固定栏让位：宽屏无悬浮导航时的会话/搜索列表底部 padding。来源：chatlist 2 个文件。 */
        val bottomBarClearance: Dp = 84.dp
        val itemGap: Dp = 12.dp
        val smallGap: Dp = 8.dp
        val tinyGap: Dp = 4.dp
        val cardPaddingHorizontal: Dp = 16.dp
        val cardPaddingVertical: Dp = 12.dp
        /** 9dp 紧凑内容行内边距：AI 输入条与通知列表卡片上下留白。来源：chatdetail 1 处 + chatlist 2 处。 */
        val contentRowInset: Dp = 9.dp
    }

    object Radius {
        /** 2dp 微小元素圆角：语音波形条与引用条。来源：ui/component 语音气泡 2 处 + 引用条 1 处。 */
        val xxs: Dp = 2.dp
        val xs: Dp = 6.dp
        val sm: Dp = 8.dp
        val control: Dp = 12.dp
        val md: Dp = 14.dp
        val card: Dp = 16.dp
        /** 10dp 紧凑容器圆角：设置筛选/状态分段按钮容器。来源：ui/screen/settings/SettingsModeration.kt 2 处 RoundedCornerShape。 */
        val compact: Dp = 10.dp
        /** 18dp 圆角：胶囊状容器（文件夹条、批量操作条、全局搜索快捷入口）。来源：chatlist 3 个文件。 */
        val pill: Dp = 18.dp
        val lg: Dp = 20.dp
        val sheet: Dp = 24.dp
        val dialog: Dp = 26.dp
        /** 10dp 气泡附属卡片圆角：转录入口/结果与翻译卡片。来源：语音气泡 4 处 + 文本气泡 1 处。 */
        val bubbleCard: Dp = 10.dp
        /** 4dp AI 气泡尾部小圆角：用户/助手气泡与流式气泡共用。来源：ui/screen/ai 3 处 RoundedCornerShape 尾角。 */
        val bubbleTail: Dp = 4.dp
    }

    /**
     * 气泡正文左右内边距：TG `ui/Cells/ChatMessageCell.java:13856-13860` 的 `layoutTextXY`。
     *
     * TG 基础值：本人 11dp；对方组尾 17dp、对方组中 11dp。再叠加 `getExtraTextX()`
     * （`ChatMessageCell.java:12313-12324`）：`bubbleRadius >= 15` 时 +2dp，`>= 11` 时 +1dp。
     * 垂直方向 TG 固定 `textY = dp(8)`，与 MD 的 8dp 一致，不动。
     */
    object BubbleText {
        /** 11dp：TG 本人气泡 / 对方组中气泡的正文左右内边距。 */
        val inset: Dp = 11.dp
        /** 17dp：TG 对方组尾气泡（贴近角侧）的正文内边距。 */
        val insetTail: Dp = 17.dp
        /** `bubbleRadius >= 15` 时的额外内边距。 */
        val radiusExtraHigh: Dp = 2.dp
        /** `bubbleRadius >= 11` 时的额外内边距。 */
        val radiusExtraMid: Dp = 1.dp
        /** 判定阈值的下限：`bubbleRadius >= 15` / `>= 11`。 */
        val radiusHighThreshold: Dp = 15.dp
        val radiusMidThreshold: Dp = 11.dp
    }

    /**
     * 群聊 / 群管理几何（对标 Murexide `ui/components/SettingsCard.kt` 与
     * `ui/chat/components/GroupMemberSheet.kt`）。
     *
     * Murexide 的分段设置表面是「同组共享、组间分段」的圆角逻辑：
     * 组外角 24dp、组内角 4dp，相邻表面之间只留 1dp 竖缝。分组标题用
     * titleSmall + primary，左内边距 32dp。成员行用 20dp 横向 / 10dp 纵向内边距、
     * 40dp 头像。这里把这些口径收成单一来源，群管理屏不再写裸 dp。
     */
    object Group {
        /** 分段设置表面外圆角：Murexide `settingsItemShape` 的 `cornerRadius = 24.dp`。 */
        val surfaceCorner: Dp = 24.dp
        /** 分段设置表面内圆角：Murexide `settingsItemShape` 的 `smallRadius = 4.dp`。 */
        val surfaceInnerCorner: Dp = 4.dp
        /** 分组标题左内边距：Murexide `SettingsGroupHeader` 的 `padding(start = 32.dp)`。 */
        val headerStart: Dp = 32.dp
        /** 分组标题上内边距：Murexide `SettingsGroupHeader` 的 `top = 16.dp`。 */
        val headerTop: Dp = 16.dp
        /** 分组标题下内边距：Murexide `SettingsGroupHeader` 的 `bottom = 8.dp`。 */
        val headerBottom: Dp = 8.dp
        /** 分段表面左右内边距：Murexide `SettingsGroupSurface` 的 `padding(horizontal = 16.dp)`。 */
        val surfaceHorizontal: Dp = 16.dp
        /** 分段表面上下缝隙：Murexide `SettingsGroupSurface` 的 `vertical = 1.dp`。 */
        val surfaceVertical: Dp = 1.dp
        /** 设置项内容左右内边距：Murexide `SettingsItem` 的 `contentPadding(horizontal = 16.dp)`。 */
        val itemHorizontal: Dp = 16.dp
        /** 设置项内容上下内边距：Murexide `SettingsItem` 的 `contentPadding(vertical = 12.dp)`。 */
        val itemVertical: Dp = 12.dp
        /** 设置项副标题行间距：Murexide `SettingsItem` 副标题 `spacedBy(4.dp)`。 */
        val itemSubtitleGap: Dp = 4.dp
        /** 成员行左右内边距：Murexide `GroupMemberSheet` 成员行 `padding(horizontal = 20.dp)`。 */
        val memberHorizontal: Dp = 20.dp
        /** 成员行上下内边距：Murexide `GroupMemberSheet` 成员行 `padding(vertical = 10.dp)`。 */
        val memberVertical: Dp = 10.dp
        /** 成员行头像与文本间距：Murexide `GroupMemberSheet` 的 `Spacer(Modifier.width(12.dp))`。 */
        val memberGap: Dp = 12.dp
        /** 群设置头像：Murexide `GroupSettingsScreen` 的 `Avatar(size = 88.dp)`。 */
        val avatar: Dp = 88.dp
        /** 成员行头像：Murexide `GroupMemberSheet` 的 `Avatar(size = 40.dp)`。 */
        val memberAvatar: Dp = 40.dp
        /** 设置项图标：Murexide `SettingsItem` 的 `Modifier.size(24.dp)`。 */
        val itemIcon: Dp = 24.dp
        /** 设置项尾箭头：Murexide `SettingsItem` 的 endIcon `Modifier.size(20.dp)`。 */
        val itemEndIcon: Dp = 20.dp
        /** 邀请二维码容器：原 `GroupInviteContent` 的 `size(248.dp)`。 */
        val inviteQr: Dp = 248.dp
        /** 群玩法功能按钮高：原 `GroupFeatureButton` 的 `height(104.dp)`。 */
        val featureHeight: Dp = 104.dp
        /** 群详情媒体内容最大高：原 `GroupDetailScreen` 的 `heightIn(max = 560.dp)`。 */
        val mediaMaxHeight: Dp = 560.dp
        /** 审计行分隔线起点：原 `GroupDetailScreen` 的 `padding(start = 52.dp)`。 */
        val auditDividerStart: Dp = 52.dp
    }

    object Story {
        val ringSize: Dp = 56.dp
        val ringAvatarSize: Dp = 48.dp
        val ringStroke: Dp = 2.5.dp
        val ringGap: Dp = 3.dp
        val addBadgeSize: Dp = 20.dp
        val addBadgeIcon: Dp = 14.dp
        val itemWidth: Dp = 68.dp
        val progressHeight: Dp = 3.dp
        val previewMinHeight: Dp = 180.dp
        val swatchSize: Dp = 36.dp
        val swatchCheckIcon: Dp = 18.dp
        val viewerButtonSize: Dp = 40.dp
        val viewerCloseIcon: Dp = 22.dp
    }

    object Stroke {
        /** 0.5dp 发丝描边：contacts 群卡片边框与 HorizontalDivider 厚度。来源：ui/screen/contacts 3 处 BorderStroke/thickness。 */
        val hairline: Dp = 0.5.dp
        /** 0.75dp 卡片描边：contacts 列表卡片与 QR 容器共用描边宽度。来源：ui/screen/contacts 4 处 BorderStroke。 */
        val hairlineBorder: Dp = 0.75.dp
        /** 1dp 气泡描边：非本人媒体/语音/文件气泡。来源：ui/component 消息气泡 3 处。 */
        val bubbleBorder: Dp = 1.dp
        /** 2dp 指示器描边：进度圈与脉冲圈。来源：气泡及聊天/联系人加载态指示器。 */
        val actionIndicator: Dp = 2.dp
        /** 3dp 操作进度描边：语音与媒体气泡的下载/播放进度圈。来源：语音气泡 2 处 + 图片/视频气泡 3 处。 */
        val actionProgress: Dp = 3.dp
        /** 1dp 常规描边：设置头像、色板、主题卡片与气泡的边框宽度。来源：ui/screen/settings 8 处 border/BorderStroke。 */
        val thin: Dp = 1.dp
        /** 2dp 强调描边：设置进度圈、主题色选中态与密码强度槽边框。来源：ui/screen/settings 18 处 strokeWidth/border。 */
        val emphasis: Dp = 2.dp
        /** 1dp 常规卡片描边：AI 审批卡与欢迎建议卡共用。来源：ui/screen/ai 2 处 BorderStroke。 */
        val border: Dp = 1.dp
        /** 1.5dp 定位高亮描边：话题通知落点消息的临时焦点框。 */
        val focus: Dp = 1.5.dp
        /** 4dp 大型进度环描边：发现页与公开频道/资料页控制块加载环。 */
        val progressRing: Dp = 4.dp
    }

    object DesignShapes {
        val extraSmall: Shape = RoundedCornerShape(Radius.xs)
        val small: Shape = RoundedCornerShape(Radius.sm)
        /** 10dp 小容器圆角：对话框内次级卡片、提示块。来源：chatdetail 12 处 RoundedCornerShape(10.dp)。 */
        val chip: Shape = RoundedCornerShape(10.dp)
        val control: Shape = RoundedCornerShape(Radius.control)
        val medium: Shape = RoundedCornerShape(Radius.control)
        val card: Shape = RoundedCornerShape(Radius.card)
        /** [Radius.pill] 对应的 Shape，用于胶囊状容器。 */
        val pill: Shape = RoundedCornerShape(Radius.pill)
        val large: Shape = RoundedCornerShape(Radius.lg)
        val extraLarge: Shape = RoundedCornerShape(Radius.sheet)
        val dialog: Shape = RoundedCornerShape(Radius.dialog)
        val capsule: Shape = CircleShape
        val full: Shape = RoundedCornerShape(percent = 50)
    }

    object Size {
        /** 236dp QR 码边长：我的二维码页主码与占位码。来源：contacts 2 处 .size(236.dp)。 */
        val qrCode: Dp = 236.dp
        val topBarHeight: Dp = 64.dp
        val topBarCollapsedHeight: Dp = 56.dp
        /**
         * 54dp 导航图标触摸框：TG `ActionBar` 的返回键帧为 `LayoutHelper.createFrame(54, 54, ...)`
         * （`ui/ActionBar/ActionBar.java:399`），媒体中心顶栏与 PhotoViewer 全屏关闭键都复用它。
         */
        val navIconTarget: Dp = 54.dp
        val bottomBarHeight: Dp = 64.dp
        val floatingBottomBarClearance: Dp = 96.dp
        val primaryButtonHeight: Dp = 56.dp
        val buttonHeight: Dp = 48.dp
        val compactButtonHeight: Dp = 38.dp
        val capsuleHeight: Dp = 42.dp
        /** 日期分隔条胶囊最大宽：TG ChatActionCell.java:1817 的 dp(272)。 */
        val chatActionMaxWidth: Dp = 272.dp
        /** 260dp 气泡媒体最大宽：图片/视频/文件气泡共用上限。来源：ui/component 消息气泡 3 处。 */
        val bubbleMediaMaxWidth: Dp = 260.dp
        val minTouchTarget: Dp = 48.dp
        /** 设置一级页单行行高：TG SettingsActivity.java:1240、Cells/TextCell.java:64（50dp）。 */
        val listRowMinHeight: Dp = 50.dp
        val leadingTileSize: Dp = 32.dp
        /** 设置页行首图标块边长：TG SettingsActivity.java:1194（iconLayout 28×28dp）。 */
        val settingsLeadingTileSize: Dp = 28.dp
        /** 设置页行首图标尺寸：TG SettingsActivity.java:1174（iconView 24×24dp）。 */
        val settingsLeadingIconSize: Dp = 24.dp
        /** 会话长按菜单最小宽度：TG DialogsActivity.java:8656/8680/8758/8819/8839 的 `setMinimumWidth(160)`。 */
        val chatListMenuMinWidth: Dp = 160.dp
        /** 频道统计页每日活跃柱状图高度（84dp）。 */
        val channelStatsChartHeight: Dp = 84.dp

        val iconSmall: Dp = 16.dp
        /** 2dp 流式光标竖条宽：AI 流式气泡末尾的闪烁光标（draw 阶段按 caret 矩形画）。 */
        val streamingCursorWidth: Dp = 2.dp
        /** 18dp 图标：搜索框内前导图标、区块标题图标。来源：chatlist 6 个文件。 */
        val iconDense: Dp = 18.dp
        val iconCompact: Dp = 20.dp
        /** 22dp 操作图标：输入栏工具栏图标（附件/表情）、AI 入口与摘要图标、22dp 进度圈。来源：chatdetail 12 个文件共 18 处 .size(22.dp)。 */
        val iconAction: Dp = 22.dp
        val iconMedium: Dp = 24.dp
        /** 28dp 图标：聊天顶栏返回/视频通话、公告与媒体分类列表的前导图标。来源：chatdetail 3 个文件共 5 处 .size(28.dp)。 */
        val iconWide: Dp = 28.dp
        val iconLarge: Dp = 32.dp
        /** 36dp 紧凑控件：状态条/横幅内的收起、重试、关闭等次级 IconButton，以及锁屏页锁图标。来源：chatdetail 4 个文件共 9 处 .size(36.dp)。 */
        val controlDense: Dp = 36.dp
        /** 40dp 控件底座：输入栏圆形按钮、表情/媒体格子、工具条图标底与 40dp IconButton。来源：chatdetail 10 个文件共 24 处 .size(40.dp)。 */
        val controlTile: Dp = 40.dp
        val actionButton: Dp = 30.dp
        /**
         * 44dp 通话记录行头像位：TG `ui/Cells/ProfileSearchCell.java:751` 的
         * `callCellStyle` 分支 `originalAvatarRect` 为 44×44dp（左 14、上 6）。
         * 行高 56 = 6 + 44 + 6（`ui/Cells/ProfileSearchCell.java:396`）。
         */
        val callHistoryTile: Dp = 44.dp
        /** 48dp 通话记录回拨位：TG `ui/CallLogActivity.java:458` 的 `createFrame(48, 48, ..., 8, 0, 8, 0)`。 */
        val callHistoryCallback: Dp = 48.dp
        /** 24dp 通话记录回拨图标：TG `drawable/menu_call_create_2_24.xml` / `menu_videocall.xml` 均为 24dp。 */
        val callHistoryCallbackIcon: Dp = 24.dp
        /**
         * 48dp 联系人行头像：Murexide `ContactListScreen.kt` 的 `ContactItemRow` 头像 48dp，
         * 与「通讯录 UI 重做」行几何目标一致（行高 68 = 48 + 上下各 10）。
         */
        val contactRowAvatar: Dp = 48.dp
        /** 68dp 联系人行高：头像 48dp + 上下各 10dp。 */
        val contactListRowHeight: Dp = 68.dp
        /** 40dp 发现页作者头像：Murexide `DiscoverScreen.kt` 作者行头像 40dp。 */
        val exploreAuthorAvatar: Dp = 40.dp
        /**
         * 56dp 字母分组条段高：TG `LetterSectionCell.java:34` 的
         * `setLayoutParams(new ViewGroup.LayoutParams(dp(12 + 64), dp(64)))`。
         * 64 − 8 为 MD 去掉 12dp 顶部偏移后的行内文字基线对齐值。
         */
        val contactsLetterSectionHeight: Dp = 56.dp
        /**
         * 135dp 全屏通话对端头像：TG `ui/VoIPFragment.java:1053` 的 `callingUserPhotoViewMini`
         * 容器 204×204、内层 `ui/Components/voip/ImageWithWavesView.java:31` 的头像 135×135，
         * 圆角 `dp(135) / 2`（`ui/VoIPFragment.java:1020`）。
         */
        val callPeerAvatar: Dp = 135.dp
        /**
         * 53.5dp 通话中控制键：TG `ui/Components/voip/VoIpSwitchLayout.java:256` 的
         * `ITEM_SIZE = 52`，帧按 `ITEM_SIZE + 1.5f` 建（`:57`、`:151`）。
         */
        val callControlButton: Dp = 53.5.dp
        /** 52dp 挂断键：TG `ui/VoIPFragment.java:1065` 的 `new VoIPToggleButton(context, 52f)`。 */
        val callEndButton: Dp = 52.dp
        /** 60dp 来电接听 / 拒接键：TG `ui/Components/voip/AcceptDeclineView.java:106` 的 `buttonWidth = dp(60)`。 */
        val callAcceptDeclineButton: Dp = 60.dp
        /** 300dp 通话结束评分卡最大宽：TG `ui/Components/voip/RateCallLayout.java` 的 `createFrame(300, ...)`。 */
        val callRatingCardWidth: Dp = 300.dp
        val listRowIcon: Dp = 34.dp
        val taskIcon: Dp = 80.dp
        val lockAvatar: Dp = 72.dp
        val listIndent: Dp = 68.dp
        val listIndentWide: Dp = 62.dp
        val dialogHeight: Dp = 420.dp
        val dialogMaxHeight: Dp = 440.dp
        val aiDialogMaxHeight: Dp = 460.dp
        /** AI 读取记录列表的最大高度：与提醒列表同高，避免审计页盖满屏幕。 */
        val auditListMaxHeight: Dp = 360.dp
        /** 审批卡参数区的最大高度：长参数滚动，避免把卡片和输入栏挤出屏幕。 */
        val approvalArgsMaxHeight: Dp = 160.dp
        /** 审批卡预览文案的最大高度：超长预览单独滚动，按钮始终可达。 */
        val approvalPreviewMaxHeight: Dp = 96.dp
        val dialogHalfHeight: Dp = 320.dp
        val pickerHeight: Dp = 220.dp
        val reminderMaxHeight: Dp = 360.dp
        val stickerPanelHeight: Dp = 280.dp
        /** 聊天输入栏圆形按钮边长：TG ChatActivityEnterView.java:2755（44×44dp）。 */
        val composerButton: Dp = 44.dp
        /**
         * 44dp 输入框最小高：TG `ui/Components/ChatActivityEnterView.java` 的 `DEFAULT_HEIGHT = 44`。
         * 当前正文行高 24dp + 上下各 10dp 内边距自然就是 44dp，这个下限是防止字号/内边距
         * 再被调小时塌回 42dp（旧值 `capsuleHeight`）。
         */
        val composerInputMinHeight: Dp = 44.dp
        /** 聊天输入栏按钮图标：TG ChatActivityEnterView.java:2718、:2721（44dp 按钮内约 26dp 图标）。 */
        val composerIcon: Dp = 26.dp
        /** 48dp 表情/贴纸格：表情与贴纸面板每行 6 格的固定格子边长，同时就是该格的触摸目标。来源：chatdetail 3 个文件各 1 处。 */
        val expressionCell: Dp = 48.dp
        /** 52dp 快捷发布卡最小高度。来源：explore 1 处 defaultMinSize；contacts 1 处同用途同值。 */
        val composerCardMinHeight: Dp = 52.dp
        val emptyIcon: Dp = 64.dp
        /** 13dp 会话行内指示图标：置顶钉、身份变更与草稿提示。来源：chatlist 2 处。 */
        val chatPinIcon: Dp = 13.dp
        /**
         * 14dp 会话行置顶钉：TG 内联置顶钉用 `msg_pin_mini`，mdpi 内在尺寸 14×14，
         * 其余密度等比（hdpi 21 / xhdpi 28 / xxhdpi 42），即 14dp。
         * 单独成 token，避免把气泡/输入栏共用的 [chatPinIcon] 一起改大。
         */
        val chatListPinIcon: Dp = 14.dp
        /** 14dp 会话行内状态图标：身份变更警告与草稿入口。来源：chatlist 2 处。 */
        val chatInlineIndicator: Dp = 14.dp
        /** 12dp 气泡元信息图标：免打扰与收藏。来源：文本气泡 2 处 + 统一气泡脚注 2 处。 */
        val bubbleMetaIcon: Dp = 12.dp
        /** 3dp 引用条宽与进度条高。来源：统一气泡引用条 1 处 + 文件气泡进度条 1 处。 */
        val actionProgressWidth: Dp = 3.dp
        /** 160dp 视频气泡媒体高度。来源：视频气泡 2 处。 */
        val videoBubbleHeight: Dp = 160.dp

        /** 56dp 会话列表头像：表 1 A 组目标值（TG 三行布局 `ui/Cells/DialogCell.java:2449`）。 */
        val chatListAvatar: Dp = 56.dp
        /**
         * 56dp 设置一级页行高：Murexide `SettingsScreen.kt` 的 `SettingsItem` 行
         * （`contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)` + 24dp 图标
         * 垂直居中），TG `SettingsActivity.java:1240` 的 50dp 行在此基础上加高到 56dp。
         */
        val settingsRowHeight: Dp = 56.dp
        /** 70dp 会话行高：TG `DialogCell.java:172` 的 `heightDefault`。 */
        val chatListRowHeight: Dp = 70.dp
        /** 76dp 会话行高（三行模式）：TG `DialogCell.java:176` 的 `heightThreeLines`。 */
        val chatListRowThreeLineHeight: Dp = 76.dp
        /** 32dp 分组标题条高度：吸顶玻璃条内容区。 */
        val chatListSectionHeaderHeight: Dp = 32.dp
        val avatarSmall: Dp = 36.dp
        val avatarMedium: Dp = 48.dp
        val avatarLarge: Dp = 64.dp
        /** 10dp 指示圆点：设置状态点、气泡色样与主题预览绿点。来源：ui/screen/settings 5 处 .size(10.dp)。 */
        val indicatorDot: Dp = 10.dp
        /** 32dp 进度环：设置阻塞用户与举报页空态/加载环。来源：ui/screen/settings 2 处 MaodouProgressRing(size)。 */
        val progressRing: Dp = 32.dp
        /** 240dp 主题预览气泡最大宽：主题工作台收发气泡预览与水印取证图上限。来源：ui/screen/settings 3 处 max 尺寸。 */
        val themeBubbleMaxWidth: Dp = 240.dp
        /** 240dp 语音气泡固定宽：TG 式语音条容器宽（MediaVoiceBubble 迁移前的一次性字面量）。 */
        val voiceBubbleWidth: Dp = 240.dp
        /** 310dp AI 消息气泡最大宽度：助手/用户流式与已完成气泡共用。来源：ui/screen/ai 2 处 widthIn。 */
        val agentMessageMaxWidth: Dp = 310.dp
        /** 15dp 紧凑任务图标：AI 任务行的人物与时间图标。来源：chatdetail 2 处 .size(15.dp)。 */
        val compactActionIcon: Dp = 15.dp
    }

    object Elevation {
        val none: Dp = 0.dp
        val subtle: Dp = 1.dp
        val card: Dp = 2.dp
        val floating: Dp = 6.dp
        val dialog: Dp = 12.dp
    }

    object Glass {
        /** 0dp 无折射透镜：默认关闭液态玻璃边缘透镜。 */
        val lensNone: Dp = 0.dp
        /** 6dp 轻模糊半径：发现页顶栏液态玻璃模糊基线。 */
        val blurSubtle: Dp = 6.dp
        /** 8dp 表面模糊半径：会话列表与设置分区液态玻璃模糊基线。 */
        val blurSurface: Dp = 8.dp
        /** 10dp 工具条模糊半径：会话批量操作条液态玻璃模糊基线。 */
        val blurBar: Dp = 10.dp
        /** 12dp 悬浮菜单模糊半径：主导航快捷菜单液态玻璃模糊基线。 */
        val blurMenu: Dp = 12.dp
        /** 14dp 悬浮条模糊半径：聊天详情浮动玻璃条默认模糊基线。 */
        val blurFloating: Dp = 14.dp
    }

    object Motion {
        const val fastMillis: Int = 150
        const val mediumMillis: Int = 220
        const val standardMillis: Int = 300
        const val slowMillis: Int = 420
        const val springDamping: Float = 0.78f
        const val springStiffness: Float = 420f
    }

    val Shapes: Shapes = Shapes(
        extraSmall = RoundedCornerShape(Radius.xs),
        small = RoundedCornerShape(Radius.sm),
        medium = RoundedCornerShape(Radius.control),
        large = RoundedCornerShape(Radius.lg),
        extraLarge = RoundedCornerShape(Radius.sheet),
    )

    val Typography: Typography = Typography(
        displayLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 44.sp, letterSpacing = (-0.02).sp),
        displayMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-0.02).sp),
        displaySmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.015).sp),
        headlineLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp, letterSpacing = (-0.02).sp),
        headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp, letterSpacing = (-0.01).sp),
        headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
        titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.01).sp),
        titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 16.sp),
        labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 14.sp),
        labelSmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp),
    )
}
