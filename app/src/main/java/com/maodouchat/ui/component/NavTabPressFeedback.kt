package com.maodouchat.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import com.maodouchat.ui.theme.LocalMotionSettings

/**
 * 导航 tab 的按压反馈。
 *
 * 底部导航（`AnimatedBottomNav.kt:148`）和侧边导航（`NavigationRailBar.kt:164`）原来都是
 * `indication = null`，且没有任何其它按压态——手指按下去界面**完全没有变化**，
 * 这正是「按下去没反应」的来源。这里补一个与 M3 状态层同量级的按压缩放。
 */
internal object NavTabPressFeedback {
    /** 按下时缩到 94%：与 M3 按钮按压层的视觉量级一致，不会像 0.82 那样跳。 */
    const val PRESSED_SCALE = 0.94f

    /** 语义键：让测试能读到当前缩放值（graphicsLayer 是绘制期效果，量不到布局）。 */
    val Scale = SemanticsPropertyKey<Float>("NavTabPressScale")
}

private var SemanticsPropertyReceiver.navTabPressScale by NavTabPressFeedback.Scale

/**
 * 按压时缩放到 [NavTabPressFeedback.PRESSED_SCALE]，松手回弹。
 * 关闭动画时 `springSpec` 退化为 `snap()`，按压立即到位。
 */
@Composable
internal fun Modifier.navTabPressFeedback(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val motion = LocalMotionSettings.current
    val scale by animateFloatAsState(
        targetValue = if (pressed) NavTabPressFeedback.PRESSED_SCALE else 1f,
        animationSpec = motion.springSpec(dampingRatio = 0.8f, stiffness = 900f),
        label = "navTabPressScale",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .semantics { navTabPressScale = scale }
}
