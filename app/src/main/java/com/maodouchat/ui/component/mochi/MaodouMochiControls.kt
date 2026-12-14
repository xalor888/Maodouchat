package com.maodouchat.ui.component.mochi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
    val scheme = MaterialTheme.colorScheme
    val shape = MaodouDesign.DesignShapes.capsule
    // 颜色仍走 M3 的 ButtonColors：禁用态的 alpha 是 M3 现算的，自己抄一份迟早会漂。
    val colors = when (style) {
        MaodouButtonStyle.Filled -> ButtonDefaults.buttonColors(
            containerColor = scheme.primary,
            contentColor = scheme.onPrimary,
        )
        MaodouButtonStyle.Tonal -> ButtonDefaults.filledTonalButtonColors(
            containerColor = scheme.secondaryContainer,
            contentColor = scheme.onSecondaryContainer,
        )
        MaodouButtonStyle.Outlined -> ButtonDefaults.outlinedButtonColors(
            contentColor = scheme.onSurface,
        )
        MaodouButtonStyle.Text -> ButtonDefaults.textButtonColors(
            contentColor = scheme.primary,
        )
        MaodouButtonStyle.Destructive -> ButtonDefaults.buttonColors(
            containerColor = scheme.error,
            contentColor = scheme.onError,
        )
    }
    val border = if (style == MaodouButtonStyle.Outlined) {
        BorderStroke(1.dp, scheme.outlineVariant)
    } else {
        null
    }
    // ButtonColors.containerColor(enabled) 在 1.4 是 internal，但实现就是这三行。
    val containerColor = if (enabled) colors.containerColor else colors.disabledContainerColor
    val contentColor = if (enabled) colors.contentColor else colors.disabledContentColor
    val interactionSource = remember { MutableInteractionSource() }
    // M3 的 ProvideContentColorTextStyle 是「合并」不是「覆盖」：调用方 SetContent 里设的
    // 颜色/字重必须留下，否则按钮文字会变样。
    val textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.labelLarge)

    // 与 M3 的 TextButton → Button → Surface 链路逐像素等价（MaodouButtonRenderTest 守着），
    // 但省掉了两层包装与一次 ProvideContentColorTextStyle：一个按钮从 10 个额外 scope 降到 4 个。
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalAbsoluteTonalElevation provides LocalAbsoluteTonalElevation.current,
        LocalTextStyle provides textStyle,
    ) {
        Box(
            modifier = modifier
                .defaultMinSize(minHeight = MaodouDesign.Size.compactButtonHeight)
                .semantics { role = Role.Button }
                .minimumInteractiveComponentSize()
                .then(if (border != null) Modifier.border(border, shape) else Modifier)
                .background(color = containerColor, shape = shape)
                .clip(shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    enabled = enabled,
                    onClick = onClick,
                ),
            propagateMinConstraints = true,
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = ButtonDefaults.MinWidth,
                        minHeight = ButtonDefaults.MinHeight,
                    )
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * M3 `IconButton` 的 **Modifier** 版本：`IconButton` → private `IconButtonImpl` 两层包装
 * 让一个图标按钮付 7 个额外 scope（`IconButton 9` vs 自绘 `5`），而它可见的东西只有
 * 48dp 触控目标 + 40dp 圆形底座 + ripple。这里保留同样的尺寸/点击/语义，把
 * `Icon(...)` 写在 `Box(contentAlignment = Center)` 里。
 *
 * 之所以是 `Modifier` 而不是 `@Composable MaodouIconButton`：多一层 composable 就多一个
 * scope，等于把省下来的又还回去。
 */
fun Modifier.maodouIconButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
): Modifier = this
    .minimumInteractiveComponentSize()
    .size(MaodouDesign.Size.controlTile)
    .clip(MaodouDesign.DesignShapes.capsule)
    .clickable(
        interactionSource = null,
        indication = ripple(),
        enabled = enabled,
        role = Role.Button,
        onClick = onClick,
    )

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
