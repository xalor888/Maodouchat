package com.maodouchat.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.shouldSkipBackdropSampling
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val CollapsingTopBarExpandedHeight = 104.dp
private val CollapsingTopBarTitleInset = MaodouDesign.Spacing.md
private val CollapsingTopBarHorizontalPadding = MaodouDesign.Spacing.xs
private val CollapsingTopBarTitleBottomPadding = MaodouDesign.Spacing.md

/** 与 Material3 LargeTopAppBar 相同的收起标题淡入曲线。 */
private val CollapsingTopBarTitleAlphaEasing = CubicBezierEasing(0.8f, 0f, 0.8f, 0.15f)

/** 标题字号从展开 26sp 连续收拢到收起 19sp（用 layer 缩放实现，等价于字号插值）。 */
private fun CollapsingTopBarTitleScale(collapsedFraction: Float): Float =
    1f - (1f - 19f / 26f) * collapsedFraction

/**
 * 顶栏的结构开关：只在塌陷进度的阈值处翻转，用普通 state 承载；
 * 连续进度不进组合体。
 */
private data class CollapsingTopBarChrome(
    val glass: Boolean,
    val divider: Boolean,
)

/**
 * M3 Collapsing Large Title TopAppBar with progressive Liquid Glass surface on scroll.
 * Expands as a generous Large Title at rest and contracts cleanly with backdrop blur when scrolled.
 *
 * 性能约定：塌陷进度 `collapsedFraction` 不在组合体里读。背景 tint/模糊、展开行高度、
 * 标题淡入淡出与分隔线透明度都在 layout / draw 的 lambda 里读；只有「是否已是玻璃底 /
 * 是否画分隔线 / 收起标题是否进语义树」这几个结构开关由 `snapshotFlow` 折算成普通 state，
 * 只在阈值处翻转一次。不用 Material3 `LargeTopAppBar` 是因为它内部的 `hideTopRowSemantics`
 * 用 `derivedStateOf` 在组合层读 `collapsedFraction`，滚动时每帧都会重组整个顶栏。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollapsingGlassLargeTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit) = {},
    actions: @Composable RowScope.() -> Unit = {},
    bottomContent: (@Composable () -> Unit)? = null
) {
    val density = LocalDensity.current
    val state = scrollBehavior.state
    val collapsedHeight = MaodouDesign.Size.topBarCollapsedHeight
    val collapsedHeightPx = with(density) { collapsedHeight.toPx() }
    val expandedRowHeightPx = with(density) { (CollapsingTopBarExpandedHeight - collapsedHeight).toPx() }

    val liquidGlassEnabled = LocalLiquidGlassEnabled.current
    val liquidGlassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (liquidGlassEnabled) LocalLiquidGlassBackdrop.current else null
    val useGlass = backdrop != null && !shouldSkipBackdropSampling(backdrop)
    val baseBg = MaterialTheme.colorScheme.background
    val scrolledContainer = MaterialTheme.colorScheme.surfaceContainer
    val dividerColor = MaterialTheme.colorScheme.outlineVariant

    // 与 Material3 LargeTopAppBar 同口径：塌陷上限 = 展开高度 - 收起高度。
    SideEffect {
        val limit = -expandedRowHeightPx
        if (state.heightOffsetLimit != limit) {
            state.heightOffsetLimit = limit
        }
    }

    // 塌陷进度只在 layout / draw 的 lambda 里读。
    val collapsedFraction = { state.collapsedFraction.coerceIn(0f, 1f) }

    val chrome = remember { mutableStateOf(CollapsingTopBarChrome(glass = false, divider = false)) }
    LaunchedEffect(backdrop, useGlass) {
        snapshotFlow {
            val fraction = collapsedFraction()
            CollapsingTopBarChrome(
                glass = useGlass && fraction > 0.04f,
                divider = fraction > 0.08f,
            )
        }.distinctUntilChanged().collect { chrome.value = it }
    }
    val bar = chrome.value

    // 语义开关：收起行 / 展开行的标题只在各自可见时进语义树，避免读屏重复朗读。
    var collapsedTitleSemantics by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { collapsedFraction() >= 0.5f }
            .distinctUntilChanged()
            .collect { collapsedTitleSemantics = it }
    }

    val scope = rememberCoroutineScope()
    val dragState = rememberDraggableState { delta ->
        state.heightOffset = state.heightOffset + delta
    }

    val surfaceModifier = if (bar.glass && backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { RectangleShape },
            effects = {
                vibrancy()
                blur((8.dp * collapsedFraction() * liquidGlassBlur).toPx())
            },
            onDrawSurface = {
                drawRect(scrolledContainer.copy(alpha = 0.55f + 0.25f * collapsedFraction()))
            },
        )
    } else {
        Modifier.drawBehind {
            val fraction = collapsedFraction()
            if (fraction > 0.04f) {
                drawRect(scrolledContainer.copy(alpha = 0.94f * fraction))
            } else {
                drawRect(baseBg)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(surfaceModifier)
            .draggable(
                orientation = Orientation.Vertical,
                state = dragState,
                onDragStopped = { velocity ->
                    val limit = state.heightOffsetLimit
                    val target = if (velocity < -125f ||
                        (velocity <= 125f && state.heightOffset < limit / 2f)
                    ) {
                        limit
                    } else {
                        0f
                    }
                    scope.launch {
                        Animatable(state.heightOffset).animateTo(
                            targetValue = target,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        ) {
                            state.heightOffset = value
                        }
                    }
                },
            )
    ) {
        // 收起行：固定 collapsedHeight（含状态栏 inset）。
        Layout(
            content = {
                Box(
                    modifier = Modifier
                        .layoutId("navigation")
                        .padding(start = CollapsingTopBarHorizontalPadding)
                ) {
                    navigationIcon()
                }
                Box(
                    modifier = Modifier
                        .layoutId("title")
                        .padding(horizontal = CollapsingTopBarHorizontalPadding)
                        .then(
                            if (collapsedTitleSemantics) Modifier
                            else Modifier.clearAndSetSemantics {}
                        )
                        .graphicsLayer {
                            alpha = CollapsingTopBarTitleAlphaEasing.transform(collapsedFraction())
                        }
                ) {
                    CollapsingTopBarTitleRow(
                        title = title,
                        subtitle = subtitle,
                        scaleFraction = collapsedFraction,
                    )
                }
                Box(
                    modifier = Modifier
                        .layoutId("actions")
                        .padding(end = CollapsingTopBarHorizontalPadding)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        content = actions,
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(TopAppBarDefaults.windowInsets),
        ) { measurables, constraints ->
            val navPlaceable = measurables.first { it.layoutId == "navigation" }
                .measure(constraints.copy(minWidth = 0))
            val actionsPlaceable = measurables.first { it.layoutId == "actions" }
                .measure(constraints.copy(minWidth = 0))
            val titleMaxWidth = (constraints.maxWidth - navPlaceable.width - actionsPlaceable.width)
                .coerceAtLeast(0)
            val titlePlaceable = measurables.first { it.layoutId == "title" }
                .measure(constraints.copy(minWidth = 0, maxWidth = titleMaxWidth))
            val layoutHeight = maxOf(collapsedHeightPx.roundToInt(), titlePlaceable.height)
            val inset = CollapsingTopBarTitleInset.roundToPx()
            var titleX = maxOf(inset, navPlaceable.width)
            if (titleX + titlePlaceable.width > constraints.maxWidth - actionsPlaceable.width) {
                titleX = (constraints.maxWidth - actionsPlaceable.width - titlePlaceable.width)
                    .coerceAtLeast(inset)
            }
            layout(constraints.maxWidth, layoutHeight) {
                navPlaceable.placeRelative(0, (layoutHeight - navPlaceable.height) / 2)
                titlePlaceable.placeRelative(titleX, (layoutHeight - titlePlaceable.height) / 2)
                actionsPlaceable.placeRelative(
                    constraints.maxWidth - actionsPlaceable.width,
                    (layoutHeight - actionsPlaceable.height) / 2,
                )
            }
        }

        // 展开行：高度随 heightOffset 从 48dp 收拢到 0，标题底部对齐并随行上移。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Horizontal))
                .clipToBounds()
                .layout { measurable, constraints ->
                    val height = (expandedRowHeightPx + state.heightOffset)
                        .coerceIn(0f, expandedRowHeightPx)
                        .roundToInt()
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val bottomPadding = CollapsingTopBarTitleBottomPadding.roundToPx()
                    layout(placeable.width, height) {
                        placeable.place(0, height - bottomPadding - placeable.height)
                    }
                }
                .padding(start = MaodouDesign.Spacing.lg, end = CollapsingTopBarHorizontalPadding),
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (collapsedTitleSemantics) Modifier.clearAndSetSemantics {}
                        else Modifier
                    )
                    .graphicsLayer { alpha = 1f - collapsedFraction() }
            ) {
                CollapsingTopBarTitleRow(
                    title = title,
                    subtitle = subtitle,
                    scaleFraction = collapsedFraction,
                )
            }
        }

        if (bottomContent != null) {
            bottomContent()
        }
        if (bar.divider) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MaodouDesign.Stroke.hairline)
                    .drawBehind {
                        drawRect(
                            color = dividerColor,
                            alpha = 0.45f * collapsedFraction(),
                        )
                    }
            )
        }
    }
}

@Composable
private fun CollapsingTopBarTitleRow(
    title: String,
    subtitle: String?,
    scaleFraction: () -> Float,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val scale = CollapsingTopBarTitleScale(scaleFraction())
                    layout((placeable.width * scale).roundToInt(), placeable.height) {
                        placeable.place(0, 0)
                    }
                }
                .graphicsLayer {
                    val scale = CollapsingTopBarTitleScale(scaleFraction())
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .semantics { heading() },
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
