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
        /** 76dp 会话行内容左缘：选区图标 + 头像 + 间距推导出的分隔线起点。来源：chatlist 4 个文件共 5 处 HorizontalDivider。 */
        val chatRowDividerStart: Dp = 76.dp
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
        /** 88dp 联系人字母条底部避让。来源：contacts 1 处 padding。 */
        val alphabetBottomClearance: Dp = 88.dp
        /** 136dp 联系人字母条顶部避让。来源：contacts 1 处 padding。 */
        val alphabetTopClearance: Dp = 136.dp
        /** 160dp 联系人选择列表最小高度。来源：contacts 2 处 heightIn(min)。 */
        val contactPickerMinHeight: Dp = 160.dp
        /** 18dp QR 卡片内边距。来源：contacts 1 处 padding。 */
        val qrInset: Dp = 18.dp
        /** 236dp QR 码边长。来源：contacts 2 处 .size(236.dp)。 */
        val qrCode: Dp = 236.dp
        /** 320dp QR 页加载占位高度。来源：contacts 1 处 height。 */
        val qrLoadingHeight: Dp = 320.dp
        /** 11dp 通知列表首行左缩进。来源：chatlist 1 处 padding。 */
        val inlineGap: Dp = 11.dp
        /** 15dp 通知列表卡片留白：通知行上下间距与批处理边缘留白。来源：chatlist 2 处 padding。 */
        val listBlockInset: Dp = 15.dp
        /** 18dp 快捷菜单水平内边距。来源：chatlist 1 处 padding。 */
        val quickMenuInset: Dp = 18.dp
        /** 96dp 快捷菜单安全区避让。来源：chatlist 1 处 vertical padding。 */
        val quickMenuMaxInset: Dp = 96.dp
        /** 220dp 快捷菜单最小宽度。来源：chatlist 1 处 widthIn。 */
        val quickMenuWidth: Dp = 220.dp
        /** 300dp 快捷菜单最大宽度。来源：chatlist 1 处 widthIn。 */
        val quickMenuWidthWide: Dp = 300.dp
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
        /** 4dp 评论卡片内层圆角。来源：explore 2 处 RoundedCornerShape(4.dp)。 */
        val commentCard: Dp = 4.dp
        /** 4dp AI 气泡尾部小圆角：用户/助手气泡与流式气泡共用。来源：ui/screen/ai 3 处 RoundedCornerShape 尾角。 */
        val bubbleTail: Dp = 4.dp
        /** 28dp QR 页面卡片圆角。来源：contacts 1 处 RoundedCornerShape(28.dp)。 */
        val qrCard: Dp = 28.dp
    }

    object Stroke {
        /** 0.5dp 发丝描边：contacts 群卡片边框与 HorizontalDivider 厚度。来源：ui/screen/contacts 3 处 BorderStroke/thickness。 */
        val hairline: Dp = 0.5.dp
        /** 0.75dp 卡片描边：contacts 列表卡片与 QR 容器共用描边宽度。来源：ui/screen/contacts 4 处 BorderStroke。 */
        val hairlineBorder: Dp = 0.75.dp
        /** 1dp 气泡描边：非本人媒体/语音/文件气泡。来源：ui/component 消息气泡 3 处。 */
        val bubbleBorder: Dp = 1.dp
        /** 2dp 指示器描边：气泡内进度圈与脉冲圈。来源：语音气泡 1 处 + 媒体图片气泡 1 处。 */
        val actionIndicator: Dp = 2.dp
        /** 3dp 操作进度描边：语音与媒体气泡的下载/播放进度圈。来源：语音气泡 2 处 + 图片/视频气泡 3 处。 */
        val actionProgress: Dp = 3.dp
        /** 1dp 常规描边：设置头像、色板、主题卡片与气泡的边框宽度。来源：ui/screen/settings 8 处 border/BorderStroke。 */
        val thin: Dp = 1.dp
        /** 2dp 强调描边：设置进度圈、主题色选中态与密码强度槽边框。来源：ui/screen/settings 18 处 strokeWidth/border。 */
        val emphasis: Dp = 2.dp
        /** 1dp 常规卡片描边：AI 审批卡与欢迎建议卡共用。来源：ui/screen/ai 2 处 BorderStroke。 */
        val border: Dp = 1.dp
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
        val topBarHeight: Dp = 64.dp
        val topBarCollapsedHeight: Dp = 56.dp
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

        val iconSmall: Dp = 16.dp
        /** 18dp 图标：搜索框内前导图标、区块标题图标。来源：chatlist 6 个文件。 */
        val iconDense: Dp = 18.dp
        val iconCompact: Dp = 20.dp
        /** 22dp 操作图标：输入栏工具栏图标（附件/表情）、AI 入口与摘要图标、22dp 进度圈。来源：chatdetail 12 个文件共 18 处 .size(22.dp)。 */
        val iconAction: Dp = 22.dp
        val iconMedium: Dp = 24.dp
        /** 28dp 图标：聊天顶栏返回/视频通话、公告与媒体分类列表的前导图标。来源：chatdetail 3 个文件共 5 处 .size(28.dp)。 */
        val iconWide: Dp = 28.dp
        /** 28dp 批量操作条容器圆角。来源：chatlist 1 处 RoundedCornerShape(28.dp)。 */
        val menuContainer: Dp = 28.dp
        /** 44dp 通知行前导底座。来源：chatlist 1 处 .size(44.dp)。 */
        val notificationRowIcon: Dp = 44.dp
        /** 72dp 通知分组分隔线左缘。来源：chatlist 1 处 HorizontalDivider padding。 */
        val noticeDividerStart: Dp = 72.dp
        /** 320dp 公告横幅最大高度。来源：chatlist 1 处 heightIn(max = 320.dp)。 */
        val announcementMaxHeight: Dp = 320.dp
        val iconLarge: Dp = 32.dp
        /** 36dp 紧凑控件：状态条/横幅内的收起、重试、关闭等次级 IconButton，以及锁屏页锁图标。来源：chatdetail 4 个文件共 9 处 .size(36.dp)。 */
        val controlDense: Dp = 36.dp
        /** 40dp 控件底座：输入栏圆形按钮、表情/媒体格子、工具条图标底与 40dp IconButton。来源：chatdetail 10 个文件共 24 处 .size(40.dp)。 */
        val controlTile: Dp = 40.dp
        val actionButton: Dp = 30.dp
        val listRowIcon: Dp = 34.dp
        val taskIcon: Dp = 80.dp
        val lockAvatar: Dp = 72.dp
        val listIndent: Dp = 68.dp
        val listIndentWide: Dp = 62.dp
        val dialogHeight: Dp = 420.dp
        val dialogMaxHeight: Dp = 440.dp
        val aiDialogMaxHeight: Dp = 460.dp
        val dialogHalfHeight: Dp = 320.dp
        val pickerHeight: Dp = 220.dp
        val reminderMaxHeight: Dp = 360.dp
        val stickerPanelHeight: Dp = 280.dp
        /** 聊天输入栏圆形按钮边长：TG ChatActivityEnterView.java:2755（44×44dp）。 */
        val composerButton: Dp = 44.dp
        /** 聊天输入栏按钮图标：TG ChatActivityEnterView.java:2718、:2721（44dp 按钮内约 26dp 图标）。 */
        val composerIcon: Dp = 26.dp
        /** 48dp 表情/贴纸格：表情与贴纸面板每行 6 格的固定格子边长，同时就是该格的触摸目标。来源：chatdetail 3 个文件各 1 处。 */
        val expressionCell: Dp = 48.dp
        /** 14dp 可见性行内图标。来源：explore 1 处 .size(14.dp)。 */
        val visibilityIcon: Dp = 14.dp
        /** 28dp 评论文字按钮高度。来源：explore 4 处 .height(28.dp)。 */
        val commentActionHeight: Dp = 28.dp
        /** 52dp 快捷发布卡最小高度。来源：explore 1 处 defaultMinSize；contacts 1 处同用途同值。 */
        val composerCardMinHeight: Dp = 52.dp
        /** 64dp 图片查看器分享按钮占位高度。来源：explore 1 处 padding(top = 64.dp)。 */
        val imageViewerActionOffset: Dp = 64.dp
        /** 82dp 快捷发布头像底座。来源：explore 1 处 .size(82.dp)。 */
        val composerAvatar: Dp = 82.dp
        /** 100dp 公共资料头像底座。来源：explore 1 处 .size(100.dp)。 */
        val profileAvatar: Dp = 100.dp
        /** 120dp 评论输入区最小高度。来源：explore 1 处 heightIn(min)。 */
        val commentInputMinHeight: Dp = 120.dp
        /** 140dp 帖子详情首图高度。来源：explore 1 处 height。 */
        val postDetailHeroHeight: Dp = 140.dp
        /** 180dp 资料横幅高度。来源：explore 1 处 height。 */
        val profileBannerHeight: Dp = 180.dp
        val emptyIcon: Dp = 64.dp
        /** 13dp 会话行内指示图标：置顶钉、身份变更与草稿提示。来源：chatlist 2 处。 */
        val chatPinIcon: Dp = 13.dp
        /** 14dp 会话行内状态图标：身份变更警告与草稿入口。来源：chatlist 2 处。 */
        val chatInlineIndicator: Dp = 14.dp
        /** 60dp 搜索结果行最小高度。来源：contacts 1 处 defaultMinSize。 */
        val searchResultRowMinHeight: Dp = 60.dp
        /** 12dp 气泡元信息图标：免打扰与收藏。来源：文本气泡 2 处 + 统一气泡脚注 2 处。 */
        val bubbleMetaIcon: Dp = 12.dp
        /** 3dp 引用条宽与进度条高。来源：统一气泡引用条 1 处 + 文件气泡进度条 1 处。 */
        val actionProgressWidth: Dp = 3.dp
        /** 160dp 视频气泡媒体高度。来源：视频气泡 2 处。 */
        val videoBubbleHeight: Dp = 160.dp

        val avatarSmall: Dp = 36.dp
        val avatarMedium: Dp = 48.dp
        val avatarLarge: Dp = 64.dp
        /** 10dp 指示圆点：设置状态点、气泡色样与主题预览绿点。来源：ui/screen/settings 5 处 .size(10.dp)。 */
        val indicatorDot: Dp = 10.dp
        /** 32dp 进度环：设置阻塞用户与举报页空态/加载环。来源：ui/screen/settings 2 处 MaodouProgressRing(size)。 */
        val progressRing: Dp = 32.dp
        /** 240dp 主题预览气泡最大宽：主题工作台收发气泡预览与水印取证图上限。来源：ui/screen/settings 3 处 max 尺寸。 */
        val themeBubbleMaxWidth: Dp = 240.dp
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
        /** 10dp 浮层卡片阴影。来源：chatlist 批量操作条 1 处 shadowElevation。 */
        val compact: Dp = 10.dp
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
