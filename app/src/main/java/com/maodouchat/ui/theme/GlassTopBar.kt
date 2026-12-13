package com.maodouchat.ui.theme

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.maodouchat.R
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 顶栏的结构开关。只在塌陷进度的阈值处翻转，所以用普通 state 承载；
 * 逐像素的进度不进组合体。
 */
private data class TopBarChrome(
    val collapsedTitle: Boolean,
    val expandedTitle: Boolean,
    val divider: Boolean,
    val glass: Boolean,
)

private fun topBarChrome(
    collapseFraction: Float,
    largeTitle: Boolean,
    useGlass: Boolean,
): TopBarChrome = TopBarChrome(
    collapsedTitle = !largeTitle || collapseFraction > 0.01f,
    expandedTitle = largeTitle && collapseFraction < 0.98f,
    divider = collapseFraction > 0.05f,
    glass = useGlass && collapseFraction > 0.04f,
)

/**
 * Collapsible MD3 + Kyant backdrop top bar supporting large display title with scroll collapse.
 *
 * 性能约定（第 5 轮）：塌陷进度 `collapseFraction` **不在组合体里读**。
 * - 背景色、模糊半径、分隔线透明度、标题淡入淡出都放到 `drawBehind` / `drawBackdrop` /
 *   `graphicsLayer` 的 lambda 里读，滚动时只重画（或只更新 layer），不重组；
 * - 只有「大标题是否还在 / 收起行标题是否可见 / 是否已是玻璃态 / 是否画分隔线」这 4 个
 *   结构分支需要进组合体，它们由 `snapshotFlow` 折算成 [TopBarChrome] 写进普通 state，
 *   值不变的写入不触发重组（Compose 1.11 的 `derivedStateOf` 在组合体里读会逐次失效，
 *   实测见 `docs/render-performance.md` §6）。
 *
 * 回归测试：`GlassTopBarRecompositionTest`（滚动 30px→40px 必须 0 次 scope 进入）。
 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollState: ScrollState? = null,
    listState: LazyListState? = null,
    largeTitle: Boolean = true,
    onBack: (() -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    belowTitleContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val collapseThresholdPx = with(density) { 56.dp.toPx() }
    val collapseFraction = remember(scrollState, listState, largeTitle, collapseThresholdPx) {
        derivedStateOf {
            if (!largeTitle) {
                1f
            } else if (listState != null) {
                if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    (listState.firstVisibleItemScrollOffset / collapseThresholdPx).coerceIn(0f, 1f)
                }
            } else if (scrollState != null) {
                (scrollState.value / collapseThresholdPx).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    val glassEnabled = LocalLiquidGlassEnabled.current
    val backdrop = LocalLiquidGlassBackdrop.current
    val blurScale = LocalLiquidGlassBlur.current
    val skipBackdropSampling = shouldSkipBackdropSampling(backdrop)
    val useGlass = glassEnabled && backdrop != null && !skipBackdropSampling

    // 结构开关：只在阈值处翻转，滚动经过阈值之间时是 0 次重组。
    val chrome = remember {
        mutableStateOf(topBarChrome(0f, largeTitle = largeTitle, useGlass = false))
    }
    LaunchedEffect(collapseFraction, largeTitle, useGlass) {
        snapshotFlow { topBarChrome(collapseFraction.value, largeTitle, useGlass) }
            .distinctUntilChanged()
            .collect { chrome.value = it }
    }
    val bar = chrome.value

    val isDark = LocalDarkTheme.current

    val idleColor = if (glassEnabled && backdrop != null) {
        MaterialTheme.colorScheme.background.copy(alpha = 0.02f)
    } else {
        MaterialTheme.colorScheme.background
    }
    val scrolledColor = if (glassEnabled && backdrop != null) {
        if (isDark) {
            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.78f)
        } else {
            MaterialTheme.colorScheme.background.copy(alpha = 0.82f)
        }
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant

    val barModifier = modifier
        .fillMaxWidth()
        .then(
            if (bar.glass && backdrop != null) {
                Modifier.drawBackdrop(
                    backdrop = backdrop,
                    shape = { MaodouDesign.Shapes.extraSmall },
                    effects = {
                        // 只在 draw 阶段读塌陷进度：滚动逐像素变化也只重画，不重组。
                        vibrancy()
                        blur(10.dp.toPx() * blurScale * collapseFraction.value)
                    },
                    highlight = null,
                    shadow = { Shadow(radius = 3.dp, alpha = 0.08f) },
                    innerShadow = { InnerShadow(radius = 2.dp, alpha = 0.08f) },
                    onDrawSurface = {
                        drawRect(lerp(idleColor, scrolledColor, collapseFraction.value))
                    },
                )
            } else {
                Modifier.drawBehind {
                    drawRect(lerp(idleColor, scrolledColor, collapseFraction.value))
                }
            }
        )

    val navContent: (@Composable () -> Unit)? = navigationIcon ?: onBack?.let { backAction ->
        {
            IconButton(
                onClick = backAction,
                modifier = Modifier.defaultMinSize(
                    minWidth = MaodouDesign.Size.minTouchTarget,
                    minHeight = MaodouDesign.Size.minTouchTarget,
                ),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                )
            }
        }
    }

    Column(modifier = barModifier.statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(MaodouDesign.Size.topBarCollapsedHeight)
                .padding(horizontal = MaodouDesign.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navContent != null) {
                navContent()
                Spacer(Modifier.width(MaodouDesign.Spacing.xs))
            } else {
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = if (largeTitle) collapseFraction.value else 1f },
                contentAlignment = Alignment.CenterStart,
            ) {
                Column {
                    // 大标题模式下收起行标题在展开时是透明的（alpha=collapseFraction），
                    // 但它仍会进入语义树——与展开块的大标题重复，读屏会念两遍、测试按文本查会撞到 2 个节点。
                    // 所以仅在它真正可见（已开始收起）时才渲染；非大标题模式照常常驻。
                    if (bar.collapsedTitle) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (!largeTitle) Modifier.semantics { heading() } else Modifier,
                        )
                    }
                    if (!subtitle.isNullOrBlank() && !largeTitle) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                content = actions,
            )
        }

        if (bar.expandedTitle) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = MaodouDesign.Spacing.screenHorizontal,
                        end = MaodouDesign.Spacing.screenHorizontal,
                        bottom = MaodouDesign.Spacing.sm,
                    )
                    .graphicsLayer { alpha = 1f - collapseFraction.value },
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(MaodouDesign.Spacing.xxs))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (belowTitleContent != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = MaodouDesign.Spacing.screenHorizontal,
                        end = MaodouDesign.Spacing.screenHorizontal,
                        bottom = MaodouDesign.Spacing.sm,
                    ),
                content = belowTitleContent,
            )
        }

        if (bar.divider) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .drawBehind {
                        drawRect(color = dividerColor, alpha = 0.55f * collapseFraction.value)
                    },
            )
        }
    }
}
