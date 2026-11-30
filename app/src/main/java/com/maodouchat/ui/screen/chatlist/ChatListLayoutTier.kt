package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.maodouchat.ui.layout.WindowWidthClass
import com.maodouchat.ui.layout.effectiveWindowWidthClass

/**
 * 会话列表的窗口宽度档位 —— **薄壳**，断点逻辑不再自己实现。
 *
 * 2026-11-30：自适应外壳（#2329）落地后，全应用有了唯一一份宽度分级实现
 * （`ui/layout/WindowWidthClass.kt`）。本文件原先自己又实现了一遍断点
 * （600 / 840 + 「手机横屏降级」），两份实现迟早会漂移，于是收敛成薄壳：
 *
 * - 档位类型直接用 [WindowWidthClass]（本文件的 [ChatListLayoutTier] 是它的 typealias）；
 * - 分级直接调 [effectiveWindowWidthClass]，不再复制断点常量。
 *
 * **必须用 [effectiveWindowWidthClass] 而不是 `windowWidthClassFor`**：后者只看宽度，
 * 手机横屏（宽度动辄 800–1000dp、高度只有 360–420dp）会被误判成平板档，
 * 于是把只有宽屏才该有的 NavigationRail / 双栏塞进手机。共享实现里已经叠了这条降级规则。
 */
internal typealias ChatListLayoutTier = WindowWidthClass

internal object ChatListLayoutTierThresholds {
    /**
     * 「列表占满整窗」的判定容差（dp）。
     *
     * 窗口宽度取自 `LocalWindowInfo.current.containerSize`（窗口尺寸），列表宽度取自实际布局宽度，
     * 两者在极少数机型上会差几个 dp（挖孔 / 分屏 / 折叠屏展开过程），留一点容差避免误判。
     */
    const val FULL_BLEED_TOLERANCE_DP = 8
}

@Composable
internal fun rememberChatListLayoutTier(): ChatListLayoutTier {
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return remember(windowSize, density) {
        effectiveWindowWidthClass(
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
 * - Medium / Expanded：宽屏外壳改用左侧 NavigationRail，底部没有栏，不需要让位；
 *   但如果列表仍然占满整个窗口（rail 尚未落地的主壳，底部仍有 tab 栏），
 *   保守按「有底栏」处理，避免最后一条会话被底栏遮住。
 */
internal fun bottomBarOverlaysChatList(
    tier: ChatListLayoutTier,
    listSpansWholeWindow: Boolean,
): Boolean = !tier.usesWideShell || listSpansWholeWindow
