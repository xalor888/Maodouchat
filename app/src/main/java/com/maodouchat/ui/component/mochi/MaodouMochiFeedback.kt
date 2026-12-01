package com.maodouchat.ui.component.mochi

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.maodouchat.ui.theme.MaodouDesign
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiProgressRing
import ui.feice.mochi.basic.MochiToastDefaults
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.rememberMochiToastState

/**
 * [MaodouProgressRing] 的默认值。抽成常量是为了能被单测直接断言——单位是角度，不是比例。
 */
object MaodouProgressRingDefaults {
    /** 整圈。Mochi 的 `sweep` 直接喂给 `drawArc` 的 sweepAngle（度）。 */
    const val FullSweepDegrees: Float = 360f
}

@Composable
fun MaodouEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    MochiEmptyState(
        title = title,
        modifier = modifier,
        message = message,
        icon = icon,
        action = action,
    )
}

/**
 * 环形进度（Mochi 封装的薄壳）。
 *
 * [sweep] 的单位是**角度**（Mochi 内部 `drawArc(startAngle, sweepAngle, ...)` 直接吃这个值），
 * 默认 360 是整圈。曾经这里误写成 `0.72f`（把「72% 的圈」当比例传），导致所有不显式传
 * sweep 的调用点只画出 0.72 度的弧——24dp 的圈上就是一个点，看起来像「加载圈不转/不显示」。
 * 需要开口仪表（iOS Gauge）时才传小于 360 的值。
 */
@Composable
fun MaodouProgressRing(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.5.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    sweep: Float = MaodouProgressRingDefaults.FullSweepDegrees,
    content: (@Composable () -> Unit)? = null,
) {
    MochiProgressRing(
        progress = progress,
        modifier = modifier,
        size = size,
        strokeWidth = strokeWidth,
        color = color,
        trackColor = trackColor,
        sweep = sweep,
        content = content,
    )
}

@Composable
fun rememberMaodouToastState(): MochiToastState = rememberMochiToastState()

@Composable
fun MaodouToastHost(
    state: MochiToastState,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    MochiToastHost(
        state = state,
        modifier = modifier.padding(top = MaodouDesign.Spacing.sm),
        colors = MochiToastDefaults.colors(
            container = scheme.inverseSurface,
            content = scheme.inverseOnSurface,
            secondary = scheme.inverseOnSurface.copy(alpha = 0.78f),
            glow = scheme.primary.copy(alpha = 0.35f),
        ),
    )
}

/**
 * Unified Material 3 + MaodouDesign dialog ensuring neutral surfaceContainerHigh (no default purple).
 */
@Composable
fun MaodouDialog(
    onDismissRequest: () -> Unit,
    title: String,
    titleContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    content: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        icon = icon,
        title = {
            if (titleContent != null) {
                titleContent()
            } else {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = scheme.onSurface,
                )
            }
        },
        text = {
            if (message != null || content != null) {
                Column {
                    if (message != null) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    content?.invoke()
                }
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        shape = MaodouDesign.DesignShapes.dialog,
        containerColor = scheme.surfaceContainerHigh,
        titleContentColor = scheme.onSurface,
        textContentColor = scheme.onSurfaceVariant,
        properties = properties,
    )
}
