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
        /** 15dp 聊天行内边距：消息气泡横向留白与 AI 任务图标。 */
        val contentGutter: Dp = 15.dp
        /** 13dp 内容行垂直内边距：媒体中心文件与网页结果行。 */
        val contentRow: Dp = 13.dp
        /** 9dp AI 输入栏垂直留白。 */
        val aiBarVertical: Dp = 9.dp
        /** 7dp 细分隔间隙：在线指示与分组概览副标题。 */
        val micro: Dp = 7.dp
        val halfDp: Dp = 0.5.dp
        val threeQuarterDp: Dp = 0.75.dp
        val lg: Dp = 16.dp
        val xl: Dp = 24.dp
        val xxl: Dp = 32.dp

        val screenHorizontal: Dp = 16.dp
        val sectionGap: Dp = 20.dp
        val itemGap: Dp = 12.dp
        val smallGap: Dp = 8.dp
        val tinyGap: Dp = 4.dp
        val cardPaddingHorizontal: Dp = 16.dp
        val cardPaddingVertical: Dp = 12.dp
    }

    object Radius {
        val xs: Dp = 6.dp
        val sm: Dp = 8.dp
        /** 5dp 细分隔线圆角：时间线细条与聊天锁输入框。 */
        val hairline: Dp = 5.dp
        val control: Dp = 12.dp
        val md: Dp = 14.dp
        val card: Dp = 16.dp
        /** 18dp 圆角：胶囊状容器（文件夹条、批量操作条、全局搜索快捷入口）。来源：chatlist 3 个文件。 */
        val pill: Dp = 18.dp
        val lg: Dp = 20.dp
        val sheet: Dp = 24.dp
        val dialog: Dp = 26.dp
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
        /** 13dp AI 进度指示器：发送与生成状态中的小图标。 */
        val iconMicro: Dp = 13.dp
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
        /** 44dp 锁屏联系人字母键宽度；同时也是 44dp 图标尺寸。 */
        val controlNarrow: Dp = 44.dp
        val actionButton: Dp = 30.dp
        val listRowIcon: Dp = 34.dp
        val emptyMediaIcon: Dp = 42.dp
        val floatingActionButton: Dp = 46.dp
        val pendingThumbnail: Dp = 56.dp
        val swipeThreshold: Dp = 52.dp
        val swipeMax: Dp = 76.dp
        val taskIcon: Dp = 80.dp
        val lockAvatar: Dp = 72.dp
        val lockHero: Dp = 80.dp
        val lockKeypadRow: Dp = 104.dp
        val groupAvatarEdit: Dp = 88.dp
        val safetyHero: Dp = 96.dp
        val mediaPlaceholderHeight: Dp = 96.dp
        val listIndent: Dp = 68.dp
        val listIndentWide: Dp = 62.dp
        val listIndentCompact: Dp = 52.dp
        val listIndentSmall: Dp = 56.dp
        val skeletonWide: Dp = 120.dp
        val dialogHeight: Dp = 420.dp
        val dialogMaxHeight: Dp = 440.dp
        val aiDialogMaxHeight: Dp = 460.dp
        val dialogLargeHeight: Dp = 400.dp
        val dialogHalfHeight: Dp = 320.dp
        val dialogQuarterHeight: Dp = 240.dp
        val groupMembersMaxHeight: Dp = 560.dp
        val sheetMaxHeight: Dp = 640.dp
        val pickerHeight: Dp = 220.dp
        val reminderMaxHeight: Dp = 360.dp
        val stickerManagerMaxHeight: Dp = 480.dp
        val textDialogMaxHeight: Dp = 280.dp
        val emojiPanelHeight: Dp = 224.dp
        val stickerPanelHeight: Dp = 280.dp
        val mediaGridCell: Dp = 112.dp
        val qrCanvas: Dp = 248.dp
        /** 聊天输入栏圆形按钮边长：TG ChatActivityEnterView.java:2755（44×44dp）。 */
        val composerButton: Dp = 44.dp
        /** 聊天输入栏按钮图标：TG ChatActivityEnterView.java:2718、:2721（44dp 按钮内约 26dp 图标）。 */
        val composerIcon: Dp = 26.dp
        /** 48dp 表情/贴纸格：表情与贴纸面板每行 6 格的固定格子边长，同时就是该格的触摸目标。来源：chatdetail 3 个文件各 1 处。 */
        val expressionCell: Dp = 48.dp
        val emptyIcon: Dp = 64.dp

        val avatarSmall: Dp = 36.dp
        val avatarMedium: Dp = 48.dp
        val avatarLarge: Dp = 64.dp
    }

    object Elevation {
        val none: Dp = 0.dp
        val subtle: Dp = 1.dp
        val card: Dp = 2.dp
        val floating: Dp = 6.dp
        val dialog: Dp = 12.dp
        val large: Dp = 24.dp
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
