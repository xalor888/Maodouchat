package com.maodouchat.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

/**
 * 窗口宽度分级（Material3 `WindowSizeClass` 的极简自实现）。
 *
 * 仓库要求依赖最小化，**不引入** `androidx.compose.material3:material3-window-size-class`，
 * 这里自己实现一个纯函数分类器 + 一层「手机横屏降级」。
 *
 * 三档（只看宽度，断点与 Material3 官方一致）：
 * - [WindowWidthClass.Compact]  ：width < 600dp —— 手机竖屏 / 手机横屏
 * - [WindowWidthClass.Medium]   ：600dp ≤ width < 840dp —— 小平板 / 折叠屏外屏 / 分屏
 * - [WindowWidthClass.Expanded] ：width ≥ 840dp —— 平板 / 折叠屏内屏 / 桌面
 *
 * [windowWidthClassFor] 是**唯一真源**（纯函数，可在单测里逐点验证边界 599/600/839/840）；
 * [effectiveWindowWidthClass] 在纯宽度分级之上叠一条「手机横屏降级」规则。
 */
enum class WindowWidthClass {
    Compact,
    Medium,
    Expanded,
    ;

    /** 是否走宽屏外壳（NavigationRail + 可选双栏）。手机（含横屏）走单栏 + 底部导航。 */
    val usesWideShell: Boolean get() = this != Compact

    /** 是否允许左右双栏（只有 Expanded 档够宽）。 */
    val supportsTwoPane: Boolean get() = this == Expanded
}

/** 宽度分级断点。改这里等于改全应用的响应式行为，单测会跟着红。 */
object WindowWidthClassThresholds {
    /** Medium 的下边界（也就是 Compact 的上边界）。 */
    const val MEDIUM_MIN_WIDTH_DP = 600

    /** Expanded 的下边界。 */
    const val EXPANDED_MIN_WIDTH_DP = 840

    /**
     * 横屏时窗口高度低于此值 → 判定为「手机横屏」。
     *
     * 现代手机横屏后的窗口宽度常常 ≥ 840dp（1080×2400 @420dpi → 横屏 914dp），
     * 光看宽度会误判成平板档，把只有平板才该有的 NavigationRail / 双栏塞进手机。
     * 手机横屏的**高度**才是它的身份特征（≈360–420dp，远低于平板的 ≥600dp）。
     */
    const val MIN_LANDSCAPE_HEIGHT_DP = 480
}

/**
 * 纯宽度分级：只看宽度，不看朝向。
 *
 * - width < 600 → [WindowWidthClass.Compact]
 * - 600 ≤ width < 840 → [WindowWidthClass.Medium]
 * - width ≥ 840 → [WindowWidthClass.Expanded]
 */
fun windowWidthClassFor(widthDp: Int): WindowWidthClass = when {
    widthDp < WindowWidthClassThresholds.MEDIUM_MIN_WIDTH_DP -> WindowWidthClass.Compact
    widthDp < WindowWidthClassThresholds.EXPANDED_MIN_WIDTH_DP -> WindowWidthClass.Medium
    else -> WindowWidthClass.Expanded
}

/** [windowWidthClassFor] 的 Dp 版本。 */
fun windowWidthClassFor(width: Dp): WindowWidthClass =
    windowWidthClassFor(width.value.roundToInt())

/**
 * 有效宽度分级 = 纯宽度分级 + 「手机横屏降级」。
 *
 * 纯宽度分级在手机横屏时会误判（横屏宽度动辄 800–1000dp），于是这里用高度把
 * 「又宽又矮」的窗口压回 [WindowWidthClass.Compact]：手机横屏保持单栏 + 底部导航，
 * 平板 / 折叠屏内屏仍然拿到宽屏外壳。
 */
fun effectiveWindowWidthClass(widthDp: Int, heightDp: Int): WindowWidthClass {
    val byWidth = windowWidthClassFor(widthDp)
    if (byWidth == WindowWidthClass.Compact) return byWidth
    return if (heightDp < WindowWidthClassThresholds.MIN_LANDSCAPE_HEIGHT_DP) {
        WindowWidthClass.Compact
    } else {
        byWidth
    }
}

/**
 * 在 [BoxWithConstraints] 作用域里算有效宽度分级。
 *
 * 用容器的实际尺寸而不是 `Configuration.screenWidthDp`：
 * 前者在分屏 / 折叠屏展开 / 平板横竖屏切换时都跟真实可用宽度一致，
 * 后者是「屏幕」尺寸，分屏时会算宽。
 */
fun BoxWithConstraintsScope.effectiveWidthClass(): WindowWidthClass =
    effectiveWindowWidthClass(
        widthDp = maxWidth.value.roundToInt(),
        heightDp = maxHeight.value.roundToInt(),
    )
