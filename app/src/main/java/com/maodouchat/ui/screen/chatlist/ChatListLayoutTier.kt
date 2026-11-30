package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * 会话列表的窗口宽度档位（Material3 `WindowSizeClass` 的极简自实现）。
 *
 * 断点与 Material3 官方一致：
 * - [ChatListLayoutTier.Compact] ：width < 600dp —— 手机竖屏 / 手机横屏
 * - [ChatListLayoutTier.Medium]  ：600dp ≤ width < 840dp —— 小平板 / 分屏
 * - [ChatListLayoutTier.Expanded]：width ≥ 840dp —— 平板 / 折叠屏内屏
 *
 * 另外叠一条「手机横屏降级」：又宽又矮（height < 480dp）的窗口压回 Compact，
 * 否则手机横屏（宽度动辄 800–1000dp）会被误判成平板档。
 */
internal enum class ChatListLayoutTier {
    Compact,
    Medium,
    Expanded,
}

internal object ChatListLayoutTierThresholds {
    /** Medium 的下边界（也就是 Compact 的上边界）。 */
    const val MEDIUM_MIN_WIDTH_DP = 600

    /** Expanded 的下边界。 */
    const val EXPANDED_MIN_WIDTH_DP = 840

    /** 横屏时窗口高度低于此值 → 判定为「手机横屏」。 */
    const val MIN_LANDSCAPE_HEIGHT_DP = 480

    /**
 * 「列表占满整窗」的判定容差（dp）。
 *
 * 窗口宽度取自 `Configuration.screenWidthDp`（窗口尺寸），列表宽度取自实际布局宽度，
 * 两者在极少数机型上会差几个 dp（挖孔 / 分屏 / 折叠屏展开过程），留一点容差避免误判。
 */
    const val FULL_BLEED_TOLERANCE_DP = 8
}

/** 纯函数：窗口宽高 → 档位。 */
internal fun chatListLayoutTierFor(widthDp: Int, heightDp: Int): ChatListLayoutTier {
    val byWidth = when {
        widthDp < ChatListLayoutTierThresholds.MEDIUM_MIN_WIDTH_DP -> ChatListLayoutTier.Compact
        widthDp < ChatListLayoutTierThresholds.EXPANDED_MIN_WIDTH_DP -> ChatListLayoutTier.Medium
        else -> ChatListLayoutTier.Expanded
    }
    if (byWidth == ChatListLayoutTier.Compact) return byWidth
    return if (heightDp < ChatListLayoutTierThresholds.MIN_LANDSCAPE_HEIGHT_DP) {
        ChatListLayoutTier.Compact
    } else {
        byWidth
    }
}

@Composable
internal fun rememberChatListLayoutTier(): ChatListLayoutTier {
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return remember(windowSize, density) {
        chatListLayoutTierFor(
            widthDp = (windowSize.width / density).toInt(),
            heightDp = (windowSize.height / density).toInt(),
        )
    }
}

/**
 * 当前**窗口**宽度（dp）。
 *
 * 用 `LocalWindowInfo.current.containerSize` 而不是 `Configuration.screenWidthDp`：
 * 后者是「屏幕」尺寸，分屏 / 折叠屏展开时会算宽，导致「列表是否占满整窗」判错；
 * 前者是真实窗口尺寸，与列表容器的实际宽度同源。
 */
@Composable
internal fun rememberChatListWindowWidthDp(): Int {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val density = LocalDensity.current.density
    return remember(windowWidthPx, density) { (windowWidthPx / density).toInt() }
}

/**
 * 底部导航栏是否覆盖在会话列表上。
 *
 * - Compact：底部有 tab 栏（悬浮胶囊 / 固定 M3 条），列表必须给它让位；
 - Medium / Expanded：宽屏外壳改用左侧 NavigationRail，底部没有栏，不需要让位；
   但如果列表仍然占满整个窗口（rail 尚未落地的主壳，底部仍有 tab 栏），
   保守按「有底栏」处理，避免最后一条会话被底栏遮住。
 */
internal fun bottomBarOverlaysChatList(
    tier: ChatListLayoutTier,
    listSpansWholeWindow: Boolean,
): Boolean = tier == ChatListLayoutTier.Compact || listSpansWholeWindow
