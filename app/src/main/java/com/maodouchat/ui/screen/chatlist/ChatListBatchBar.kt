package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.glassSurface

/**
 * Floating M3 Liquid Glass batch action dock during chat multi-selection.
 */
@Composable
internal fun ChatListMultiSelectBar(
    visible: Boolean,
    hasSelection: Boolean,
    onBatchPin: () -> Unit,
    onBatchMarkRead: () -> Unit,
    onBatchMute: () -> Unit,
    onBatchArchive: () -> Unit,
    onBatchDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glassEnabled = LocalLiquidGlassEnabled.current
    val glassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (glassEnabled) LocalLiquidGlassBackdrop.current else null
    val shape = RoundedCornerShape(28.dp)
    val surfaceBg = MaterialTheme.colorScheme.surfaceContainerHigh

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact)
    ) {
        val glassModifier = if (backdrop != null) {
            val tint = surfaceBg.copy(alpha = 0.78f)
            Modifier.glassSurface(
                backdrop = backdrop,
                shape = shape,
                tint = tint,
                blurRadius = 10.dp * glassBlur,
            )
        } else {
            Modifier
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(glassModifier),
            shape = shape,
            color = if (backdrop != null) Color.Transparent else surfaceBg,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            tonalElevation = MaodouDesign.Elevation.floating,
            shadowElevation = 10.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.tight),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BatchBarAction(
                    icon = Icons.Outlined.PushPin,
                    label = stringResource(R.string.chat_pin),
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onBatchPin,
                    modifier = Modifier.weight(1f)
                )
                BatchBarAction(
                    icon = Icons.Outlined.DoneAll,
                    label = stringResource(R.string.chat_mark_read),
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onBatchMarkRead,
                    modifier = Modifier.weight(1f)
                )
                BatchBarAction(
                    icon = Icons.Outlined.NotificationsOff,
                    label = stringResource(R.string.swipe_mute),
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onBatchMute,
                    modifier = Modifier.weight(1f)
                )
                BatchBarAction(
                    icon = Icons.Outlined.Archive,
                    label = stringResource(R.string.chat_archive),
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onBatchArchive,
                    modifier = Modifier.weight(1f)
                )
                BatchBarAction(
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.chat_delete),
                    enabled = hasSelection,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = onBatchDelete,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BatchBarAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .clip(MaodouDesign.DesignShapes.pill)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = MaodouDesign.Spacing.tight, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
