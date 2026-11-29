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

@Composable
fun MaodouProgressRing(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.5.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    sweep: Float = 0.72f,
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
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
            )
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
