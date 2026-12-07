package com.maodouchat.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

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
