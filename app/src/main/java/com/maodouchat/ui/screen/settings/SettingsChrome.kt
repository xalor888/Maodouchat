package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 设置域共用几何：真实底栏高度 + 系统导航栏 inset。
 *
 * 悬浮胶囊底栏高 64dp + 上下外边距 8/10dp = 82dp；一级页在真实几何 + navigationBars inset
 * 之外再与项目统一 token `FloatingBottomBarContentPadding`（128dp）取较大值，
 * 保证窄屏/手势条机型滚到底时最后一行仍完整可见、可点。
 */
internal object SettingsChrome {
    /** 悬浮胶囊底栏：64dp 胶囊 + 8dp 上边距 + 10dp 下边距。 */
    val FloatingDockHeight: Dp = 82.dp

    /** 固定底栏：AnimatedBottomNav 的 64dp 条高。 */
    val PinnedDockHeight: Dp = MaodouDesign.Size.bottomBarHeight
}

/**
 * 设置一级页（tab 内、有悬浮/固定底栏）的列表底部留白。
 * 直接由系统 inset + 底栏几何推导，不再引用硬编码常量。
 */
@Composable
internal fun rememberSettingsBottomPadding(floatingDock: Boolean = true): Dp {
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dock = if (floatingDock) SettingsChrome.FloatingDockHeight else SettingsChrome.PinnedDockHeight
    val geometry = dock + navigationBar + MaodouDesign.Spacing.md
    return if (floatingDock) geometry.coerceAtLeast(FloatingBottomBarContentPadding) else geometry
}

/** 设置二级页（全屏、无底栏）的列表底部留白：导航栏 inset + 一个段落间距。 */
@Composable
internal fun rememberSecondaryScreenBottomPadding(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + MaodouDesign.Spacing.xxl

/**
 * 等宽分段控件。
 *
 * 之前隐私弹窗里的三个 `FilterChip` 挤在 `Row(spacedBy)` 里，既没有 `fillMaxWidth` 也没有
 * `weight`——英文文案（Nobody）在窄弹窗里被压成 `Nobod` / `y`，三个按钮宽度还不一致。
 * 这里每个分段固定 `weight(1f)`、文本 `maxLines = 1` + 省略号，宽度永远三等分。
 */
@Composable
internal fun SettingsSegmentedRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.listRowMinHeight)
            .clip(MaodouDesign.DesignShapes.capsule)
            .background(scheme.surfaceContainerHighest)
            .padding(MaodouDesign.Spacing.xxs)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == safeIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(MaodouDesign.DesignShapes.capsule)
                    .background(if (selected) scheme.primary else Color.Transparent)
                    .selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(index) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.tight),
                )
            }
        }
    }
}

/** 分区小标题（卡片外的分组说明）。 */
@Composable
internal fun SettingsSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .heightIn(min = MaodouDesign.Size.controlTile)
            .padding(
                start = MaodouDesign.Spacing.screenHorizontal + MaodouDesign.Spacing.xs,
                end = MaodouDesign.Spacing.screenHorizontal,
                bottom = MaodouDesign.Spacing.xs,
            ),
    )
}

/** 加载态：转圈 + 文案（列表类页面的首屏/刷新占位）。 */
@Composable
internal fun SettingsLoadingRow(
    modifier: Modifier = Modifier,
    message: String = stringResource(R.string.settings_state_loading),
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaodouDesign.Spacing.screenHorizontal,
                vertical = MaodouDesign.Spacing.lg,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(MaodouDesign.Size.iconDense),
            strokeWidth = MaodouDesign.Stroke.emphasis,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.size(MaodouDesign.Spacing.sm))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalChatPalette.current.textSecondary,
        )
    }
}

/** 空态：标题 + 说明。 */
@Composable
internal fun SettingsEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaodouDesign.Spacing.screenHorizontal,
                vertical = MaodouDesign.Spacing.xxl,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 错误态：红色说明 + 可选重试按钮。 */
@Composable
internal fun SettingsErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = MaodouDesign.Spacing.screenHorizontal,
                vertical = MaodouDesign.Spacing.lg,
            ),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        if (onRetry != null) {
            MaodouButton(onClick = onRetry, style = MaodouButtonStyle.Tonal) {
                Text(stringResource(R.string.settings_state_retry))
            }
        }
    }
}

/** 当前状态说明行：紧贴开关下方，读屏与视觉都能拿到「当前状态 + 作用」。 */
@Composable
internal fun SettingsStateCaption(
    text: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    val content = text.ifBlank { stringResource(R.string.settings_state_unknown) }
    Text(
        text = content,
        style = MaterialTheme.typography.bodySmall,
        color = if (highlight) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = MaodouDesign.Spacing.screenHorizontal + MaodouDesign.Spacing.lg,
                end = MaodouDesign.Spacing.screenHorizontal + MaodouDesign.Spacing.lg,
                top = MaodouDesign.Spacing.xs,
                bottom = MaodouDesign.Spacing.md,
            )
            .semantics { contentDescription = content },
    )
}
