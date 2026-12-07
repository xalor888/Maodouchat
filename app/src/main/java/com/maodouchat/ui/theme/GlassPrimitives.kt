package com.maodouchat.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.maodouchat.R

@Composable
private fun defaultGlassSurfaceColor(): Color {
    val isDark = LocalDarkTheme.current
    return if (LocalLiquidGlassEnabled.current) {
        if (isDark) {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.76f)
        }
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
}

@Composable
private fun defaultGlassBorderColor(): Color {
    val isDark = LocalDarkTheme.current
    return if (LocalLiquidGlassEnabled.current) {
        if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }
}

/**
 * Reusable Kyant backdrop 2.0 glass card/surface.
 * Falls back cleanly to a solid MD3 container when Liquid Glass is disabled or no backdrop is active.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaodouDesign.DesignShapes.card,
    color: Color = defaultGlassSurfaceColor(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color? = defaultGlassBorderColor(),
    blurRadius: Dp = 10.dp,
    lensHeight: Dp = 0.dp,
    lensAmount: Dp = 0.dp,
    enabled: Boolean = LocalLiquidGlassEnabled.current,
    backdrop: Backdrop? = LocalLiquidGlassBackdrop.current,
    content: @Composable BoxScope.() -> Unit,
) {
    val effectiveBlur = blurRadius * LocalLiquidGlassBlur.current
    val resolvedSurfaceColor = if (enabled && backdrop != null) {
        color
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    val borderedModifier = if (borderColor != null) {
        modifier.border(width = 0.75.dp, color = borderColor, shape = shape)
    } else {
        modifier
    }

    if (enabled && backdrop != null) {
        Box(
            modifier = borderedModifier.liquidGlass(
                enabled = true,
                backdrop = backdrop,
                shape = shape,
                surfaceColor = resolvedSurfaceColor,
                blurRadius = effectiveBlur,
                lensHeight = lensHeight,
                lensAmount = lensAmount,
                showHighlight = liquidGlassHighlightEnabled(),
            ),
            content = {
                ProvideLiquidGlassContentColor(
                    glassColor = resolvedSurfaceColor,
                    preferredColor = contentColor,
                ) {
                    content()
                }
            }
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = resolvedSurfaceColor,
            contentColor = contentColor,
            border = borderColor?.let { BorderStroke(0.75.dp, it) },
            tonalElevation = MaodouDesign.Elevation.none,
        ) {
            Box(content = content)
        }
    }
}

/**
 * Reusable Kyant backdrop 2.0 glass capsule for pills, search bars, and compact floating actions.
 */
@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    height: Dp = MaodouDesign.Size.capsuleHeight,
    color: Color = defaultGlassSurfaceColor(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color? = defaultGlassBorderColor(),
    blurRadius: Dp = 8.dp,
    lensHeight: Dp = 10.dp,
    lensAmount: Dp = 20.dp,
    contentPadding: PaddingValues = PaddingValues(
        horizontal = MaodouDesign.Spacing.lg,
        vertical = MaodouDesign.Spacing.sm,
    ),
    content: @Composable RowScope.() -> Unit,
) {
    val shape = MaodouDesign.DesignShapes.capsule
    val clickModifier = if (onClick != null) {
        Modifier
            .clip(shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
    } else {
        Modifier.clip(shape)
    }

    GlassSurface(
        modifier = modifier
            .defaultMinSize(minHeight = height)
            .then(clickModifier),
        shape = shape,
        color = color,
        contentColor = contentColor,
        borderColor = borderColor,
        blurRadius = blurRadius,
        lensHeight = lensHeight,
        lensAmount = lensAmount,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = height)
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            content = content,
        )
    }
}

/**
 * Collapsible MD3 + Kyant backdrop top bar supporting large display title with scroll collapse.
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
    val collapseFraction by remember(scrollState, listState, largeTitle, collapseThresholdPx) {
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
    val barColor = lerp(idleColor, scrolledColor, collapseFraction)

    val barModifier = if (glassEnabled && backdrop != null && collapseFraction > 0.04f) {
        modifier
            .fillMaxWidth()
            .liquidGlass(
                enabled = true,
                backdrop = backdrop,
                shape = MaodouDesign.Shapes.extraSmall,
                surfaceColor = barColor,
                blurRadius = (10.dp * LocalLiquidGlassBlur.current) * collapseFraction,
                showHighlight = false,
            )
    } else {
        modifier
            .fillMaxWidth()
            .background(barColor)
    }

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
                    contentDescription = androidx.compose.ui.res.stringResource(R.string.common_back),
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
                    .graphicsLayer { alpha = if (largeTitle) collapseFraction else 1f },
                contentAlignment = Alignment.CenterStart,
            ) {
                Column {
                    // 大标题模式下收起行标题在展开时是透明的（alpha=collapseFraction），
                    // 但它仍会进入语义树——与展开块的大标题重复，读屏会念两遍、测试按文本查会撞到 2 个节点。
                    // 所以仅在它真正可见（已开始收起）时才渲染；非大标题模式照常常驻。
                    if (!largeTitle || collapseFraction > 0.01f) {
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

        if (largeTitle) {
            val expandFraction = 1f - collapseFraction
            if (expandFraction > 0.02f) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = MaodouDesign.Spacing.screenHorizontal,
                            end = MaodouDesign.Spacing.screenHorizontal,
                            bottom = (MaodouDesign.Spacing.sm.value * expandFraction).dp,
                        )
                        .graphicsLayer { alpha = expandFraction },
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

        if (collapseFraction > 0.05f) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f * collapseFraction),
            )
        }
    }
}

/**
 * Unified Liquid Glass + MD3 screen scaffold.
 * Captures body content in a Kyant [rememberLayerBackdrop] layer and supplies that backdrop to
 * sibling chrome (`topBar`, `bottomBar`, `floatingActionButton`, `snackbarHost`) without self-draw recursion.
 */
@Composable
fun GlassScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = MaterialTheme.colorScheme.onBackground,
    content: @Composable (PaddingValues) -> Unit,
) {
    val glassEnabled = LocalLiquidGlassEnabled.current
    val contentBackdrop = rememberLayerBackdrop {
        drawRect(containerColor)
        drawContent()
    }
    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    val contentPadding = PaddingValues(
        top = with(density) { topBarHeightPx.toDp() },
        bottom = with(density) { bottomBarHeightPx.toDp() },
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(containerColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (glassEnabled) {
                            Modifier.layerBackdrop(contentBackdrop)
                        } else {
                            Modifier
                        }
                    )
                    .background(containerColor),
            ) {
                ProvideSampledBackdropScope(contentBackdrop.takeIf { glassEnabled }) { content(contentPadding) }
            }

            CompositionLocalProvider(
                LocalLiquidGlassBackdrop provides if (glassEnabled) contentBackdrop else null,
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { topBarHeightPx = it.height },
                ) {
                    topBar()
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        .onSizeChanged { bottomBarHeightPx = it.height },
                ) {
                    bottomBar()
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = MaodouDesign.Spacing.lg,
                            bottom = with(density) { bottomBarHeightPx.toDp() } + MaodouDesign.Spacing.lg,
                        ),
                ) {
                    floatingActionButton()
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            horizontal = MaodouDesign.Spacing.lg,
                            vertical = with(density) { bottomBarHeightPx.toDp() } + MaodouDesign.Spacing.sm,
                        ),
                ) {
                    snackbarHost()
                }
            }
        }
    }
}
