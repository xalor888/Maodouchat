package com.maodouchat.ui.component.mochi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.contrastRatio
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiSlider
import ui.feice.mochi.basic.MochiSliderDefaults
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiSwitchDefaults

enum class MaodouButtonStyle {
    Filled,
    Tonal,
    Outlined,
    Text,
    Destructive,
}

@Composable
fun MaodouButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: MaodouButtonStyle = MaodouButtonStyle.Filled,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = MaodouDesign.DesignShapes.capsule
    val minHeight = MaodouDesign.Size.compactButtonHeight
    when (style) {
        MaodouButtonStyle.Filled -> Button(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minHeight = minHeight),
            enabled = enabled,
            shape = shape,
            contentPadding = contentPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            content = content,
        )
        MaodouButtonStyle.Tonal -> FilledTonalButton(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minHeight = minHeight),
            enabled = enabled,
            shape = shape,
            contentPadding = contentPadding,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            content = content,
        )
        MaodouButtonStyle.Outlined -> OutlinedButton(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minHeight = minHeight),
            enabled = enabled,
            shape = shape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            contentPadding = contentPadding,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            content = content,
        )
        MaodouButtonStyle.Text -> TextButton(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minHeight = minHeight),
            enabled = enabled,
            shape = shape,
            contentPadding = contentPadding,
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.primary,
            ),
            content = content,
        )
        MaodouButtonStyle.Destructive -> Button(
            onClick = onClick,
            modifier = modifier.defaultMinSize(minHeight = minHeight),
            enabled = enabled,
            shape = shape,
            contentPadding = contentPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            content = content,
        )
    }
}

@Composable
fun MaodouSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val thumbColor = Color.White
    val checkedTrackColor = if (contrastRatio(thumbColor, scheme.primary) >= 2.6f) {
        scheme.primary
    } else {
        scheme.inversePrimary
    }
    // 无障碍：MochiSwitch 本身不带文字，孤立使用时 TalkBack 只会念「开关，已关闭」。
    // 调用方传进来的 contentDescription 必须真的挂上去——曾经这里两个分支写成同一个
    // Modifier（形参被静默丢弃），传了名字的调用点等于没传。
    val semanticsModifier = Modifier
        .minimumInteractiveComponentSize()
        .then(
            if (contentDescription.isNullOrBlank()) Modifier
            else Modifier.semantics { this.contentDescription = contentDescription },
        )
        .then(modifier)
    MochiSwitch(
        checked = checked,
        onCheckedChange = { next -> onCheckedChange?.invoke(next) },
        modifier = semanticsModifier,
        enabled = enabled && onCheckedChange != null,
        colors = MochiSwitchDefaults.colors(
            checkedTrack = checkedTrackColor,
            uncheckedTrack = scheme.surfaceContainerHighest,
            thumb = thumbColor,
            thumbShadow = Color.Black.copy(alpha = 0.22f),
        ),
    )
}

/**
 * Purely visual switch for full-row toggle items ([MaodouListSwitchRow]), clearing nested child
 * semantics so TalkBack and SemanticsAudit see a single labeled 52dp+ row target.
 */
@Composable
fun MaodouSwitchVisualOnly(
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val thumbColor = Color.White
    val checkedTrackColor = if (contrastRatio(thumbColor, scheme.primary) >= 2.6f) {
        scheme.primary
    } else {
        scheme.inversePrimary
    }
    Box(modifier = modifier.clearAndSetSemantics {}) {
        MochiSwitch(
            checked = checked,
            onCheckedChange = {},
            enabled = enabled,
            colors = MochiSwitchDefaults.colors(
                checkedTrack = checkedTrackColor,
                uncheckedTrack = scheme.surfaceContainerHighest,
                thumb = thumbColor,
                thumbShadow = Color.Black.copy(alpha = 0.22f),
            ),
        )
    }
}

@Composable
fun MaodouSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    MochiSlider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        colors = MochiSliderDefaults.colors(
            activeTrack = scheme.primary,
            inactiveTrack = scheme.surfaceContainerHighest,
            thumb = Color.White,
            thumbShadow = Color.Black.copy(alpha = 0.22f),
            tick = scheme.outline,
        ),
    )
}

@Composable
fun MaodouSegmentedControl(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    items: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    MochiSegmentedControl(
        selectedIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        onSelect = onSelect,
        items = items.toImmutableList(),
        modifier = modifier,
        enabled = enabled,
        colors = MochiSegmentedDefaults.colors(
            track = scheme.surfaceContainerHigh,
            thumb = scheme.surfaceContainerLowest,
            selectedContent = scheme.onSurface,
            content = scheme.onSurfaceVariant,
            shadow = Color.Black.copy(alpha = 0.14f),
        ),
        behavior = MochiSegmentedDefaults.behavior(
            height = MaodouDesign.Size.minTouchTarget,
        ),
    )
}

@Composable
fun MaodouChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showCheck: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = MaodouDesign.DesignShapes.capsule,
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            borderColor = scheme.outlineVariant,
            selectedBorderColor = scheme.primary,
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = scheme.surfaceContainerLow,
            labelColor = scheme.onSurface,
            iconColor = scheme.onSurfaceVariant,
            selectedContainerColor = scheme.primary,
            selectedLabelColor = scheme.onPrimary,
            selectedLeadingIconColor = scheme.onPrimary,
        ),
        leadingIcon = leadingIcon ?: if (selected && showCheck) {
            {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            null
        },
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MaodouChipGroup(
    modifier: Modifier = Modifier,
    spacing: androidx.compose.ui.unit.Dp = MaodouDesign.Spacing.sm,
    content: @Composable () -> Unit,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing),
    ) {
        content()
    }
}
