package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.accessibleSecondaryText
import com.maodouchat.ui.theme.LocalDarkTheme
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.liquidGlass

/**
 * Shared Kyant Liquid Glass floating surface helper for chat overlay chrome (composer capsule,
 * search bar, selection bar, and popup menus). Automatically uses real backdrop blur when outside
 * `.layerBackdrop(...)`, with an accessible Material 3 fallback.
 */
@Composable
internal fun Modifier.chatFloatingGlassSurface(
    shape: Shape,
    blurRadius: Dp = MaodouDesign.Spacing.rowGutter,
    lensHeight: Dp = MaodouDesign.Elevation.none,
    lensAmount: Dp = MaodouDesign.Elevation.none,
    alphaOverride: Float? = null,
): Modifier {
    val isDark = LocalDarkTheme.current
    val enabled = LocalLiquidGlassEnabled.current
    val backdrop = LocalLiquidGlassBackdrop.current
    val glassAlpha = alphaOverride ?: if (enabled && backdrop != null) {
        if (isDark) 0.64f else 0.78f
    } else {
        if (isDark) 0.96f else 0.98f
    }
    val baseColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val strokeColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    return this
        .liquidGlass(
            enabled = enabled,
            backdrop = backdrop,
            shape = shape,
            surfaceColor = baseColor.copy(alpha = glassAlpha),
            blurRadius = blurRadius * LocalLiquidGlassBlur.current,
            lensHeight = lensHeight,
            lensAmount = lensAmount,
            showHighlight = !isDark,
        )
        .border(MaodouDesign.Spacing.threeQuarterDp, strokeColor, shape)
}

/** Inline composer banner when editing an existing message (Telegram-grade inline compose strip). */
@Composable
internal fun ComposerEditingStrip(
    originalPreview: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)
            .clip(RoundedCornerShape(MaodouDesign.Radius.md))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
            .padding(start = MaodouDesign.Spacing.compact, end = MaodouDesign.Spacing.xs, top = MaodouDesign.Spacing.tight, bottom = MaodouDesign.Spacing.tight),
    ) {
        Box(
            modifier = Modifier
                .width(MaodouDesign.Spacing.dense)
                .heightIn(min = MaodouDesign.Size.iconWide)
                .clip(RoundedCornerShape(MaodouDesign.Spacing.xxs))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.chat_editing_bar),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = originalPreview,
                style = MaterialTheme.typography.bodySmall,
                color = accessibleSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onCancel, modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.common_cancel),
                tint = accessibleSecondaryText(),
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
            )
        }
    }
}

/** Compact pill shown above the composer when Silent Send is toggled on. */
@Composable
internal fun SilentSendStatusPill(
    visible: Boolean,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.dense)
            .clip(MaodouDesign.DesignShapes.control)
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
            .padding(start = MaodouDesign.Spacing.compact, end = MaodouDesign.Spacing.xs, top = MaodouDesign.Spacing.xxs, bottom = MaodouDesign.Spacing.xxs),
    ) {
        Icon(
            imageVector = Icons.Default.NotificationsOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(MaodouDesign.Spacing.rowGutter),
        )
        Text(
            text = stringResource(R.string.chat_silent_active),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDisable, modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.common_close),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(MaodouDesign.Size.iconSmall),
            )
        }
    }
}
