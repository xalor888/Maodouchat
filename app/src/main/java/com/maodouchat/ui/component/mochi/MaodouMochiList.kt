package com.maodouchat.ui.component.mochi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListColors
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListSliderRow
import ui.feice.mochi.list.MochiListStatusChip

object MaodouListDefaults {
    @Composable
    fun colors(
        container: Color = MaterialTheme.colorScheme.surfaceContainerLow,
        content: Color = MaterialTheme.colorScheme.onSurface,
        secondary: Color = MaterialTheme.colorScheme.onSurfaceVariant,
        divider: Color = MaterialTheme.colorScheme.outlineVariant,
        highlight: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
        accent: Color = MaterialTheme.colorScheme.primary,
        destructive: Color = MaterialTheme.colorScheme.error,
        chevron: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    ): MochiListColors = MochiListDefaults.colors(
        container = container,
        content = content,
        secondary = secondary,
        divider = divider,
        highlight = highlight,
        accent = accent,
        destructive = destructive,
        chevron = chevron,
    )
}

@Composable
fun MaodouListSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    colors: MochiListColors = MaodouListDefaults.colors(),
    animateHeight: Boolean = true,
    content: @Composable () -> Unit,
) {
    MochiListSection(
        modifier = modifier,
        header = header,
        footer = footer,
        colors = colors,
        animateHeight = animateHeight,
        content = content,
    )
}

@Composable
fun MaodouListCard(
    modifier: Modifier = Modifier,
    colors: MochiListColors = MaodouListDefaults.colors(),
    showDividers: Boolean = true,
    animateHeight: Boolean = true,
    content: @Composable () -> Unit,
) {
    MochiListCard(
        modifier = modifier,
        colors = colors,
        showDividers = showDividers,
        animateHeight = animateHeight,
        content = content,
    )
}

/**
 * Leading icon badge matching Settings / Mochi list visual hierarchy.
 */
@Composable
fun MaodouLeadingIconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = tint.copy(alpha = 0.14f),
    size: Dp = MaodouDesign.Size.leadingTileSize,
    iconSize: Dp = 18.dp,
    shape: Shape = MaodouDesign.DesignShapes.small,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun MaodouListRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    subtitle: String? = null,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable () -> Unit)? = null,
    chevron: Boolean = onClick != null && trailing == null,
    checked: Boolean = false,
    loading: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
    titleTrailing: (@Composable () -> Unit)? = null,
    statusText: String? = null,
    statusContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    statusContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    leadingStyle: MochiListLeadingStyle = if (leading != null || leadingIcon != null) {
        MochiListLeadingStyle.Tile
    } else {
        MochiListLeadingStyle.Symbol
    },
    colors: MochiListColors = MaodouListDefaults.colors(),
) {
    val resolvedLeading: (@Composable () -> Unit)? = leading ?: leadingIcon?.let { vector ->
        {
            val iconColor = if (destructive) MaterialTheme.colorScheme.error else leadingIconTint
            MaodouLeadingIconTile(icon = vector, tint = iconColor)
        }
    }
    val resolvedStatus: (@Composable () -> Unit)? = statusText?.takeIf { it.isNotBlank() }?.let { badge ->
        {
            MaodouStatusChip(
                text = badge,
                containerColor = statusContainerColor,
                contentColor = statusContentColor,
            )
        }
    }
    MochiListRow(
        title = title,
        modifier = modifier,
        onClick = onClick,
        subtitle = subtitle,
        value = value,
        leading = resolvedLeading,
        trailing = trailing,
        chevron = chevron,
        checked = checked,
        loading = loading,
        enabled = enabled,
        destructive = destructive,
        colors = colors,
        titleTrailing = titleTrailing,
        status = resolvedStatus,
        leadingStyle = leadingStyle,
        leadingSize = MaodouDesign.Size.leadingTileSize,
    )
}

@Composable
fun MaodouListSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color = MaterialTheme.colorScheme.primary,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: MochiListColors = MaodouListDefaults.colors(),
) {
    MaodouListRow(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        leading = leading,
        leadingIcon = leadingIcon,
        leadingIconTint = leadingIconTint,
        onClick = if (enabled) {
            { onCheckedChange(!checked) }
        } else {
            null
        },
        chevron = false,
        enabled = enabled,
        colors = colors,
        trailing = {
            MaodouSwitchVisualOnly(
                checked = checked,
                enabled = enabled,
            )
        },
    )
}

@Composable
fun MaodouListSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    valueText: String? = null,
    supportingText: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: MochiListColors = MaodouListDefaults.colors(),
) {
    MochiListSliderRow(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        leading = leading,
        trailing = trailing,
        colors = colors,
        title = title,
        valueText = valueText,
        supportingText = supportingText,
        onValueChangeFinished = onValueChangeFinished,
    )
}

@Composable
fun MaodouListButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    centered: Boolean = true,
    colors: MochiListColors = MaodouListDefaults.colors(),
) {
    MochiListButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        destructive = destructive,
        centered = centered,
        colors = colors,
    )
}

@Composable
fun MaodouStatusChip(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    MochiListStatusChip(
        text = text,
        modifier = modifier.padding(vertical = 1.dp),
        icon = icon,
        containerColor = containerColor,
        contentColor = contentColor,
    )
}
