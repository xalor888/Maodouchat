package com.maodouchat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

val LocalLiquidGlassEnabled = staticCompositionLocalOf { true }
val LocalLiquidGlassBlur = staticCompositionLocalOf { 1f }
val LocalLiquidGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

private const val DEFAULT_MINIMUM_TEXT_CONTRAST = 4.5f

private data class LiquidGlassContrastContext(
    val glassColor: Color,
    val backgroundColor: Color,
    val minimumContrast: Float,
)

private val LocalLiquidGlassContrastContext =
    compositionLocalOf<LiquidGlassContrastContext?> { null }

@Composable
fun Modifier.liquidGlass(
    enabled: Boolean,
    backdrop: Backdrop?,
    shape: Shape,
    surfaceColor: Color,
    blurRadius: Dp = 6.dp,
    lensHeight: Dp = 0.dp,
    lensAmount: Dp = 0.dp,
    showHighlight: Boolean = true,
): Modifier {
    if (!enabled || shouldSkipBackdropSampling(backdrop)) {
        return clip(shape).background(surfaceColor)
    }

    return drawBackdrop(
        backdrop = backdrop!!,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
            val maxLens = size.minDimension * 0.45f
            if (lensHeight > 0.dp && lensAmount > 0.dp && maxLens > 1f) {
                lens(minOf(lensHeight.toPx(), maxLens), lensAmount.toPx())
            }
        },
        highlight = if (showHighlight) {
            { Highlight.Plain }
        } else {
            null
        },
        shadow = { Shadow(radius = 3.dp, alpha = 0.08f) },
        innerShadow = { InnerShadow(radius = 2.dp, alpha = 0.08f) },
        onDrawSurface = {
            drawRect(surfaceColor)
        }
    )
}

internal fun liquidGlassContentColor(
    preferredColor: Color,
    glassColor: Color,
    backgroundColor: Color,
    minimumContrast: Float = DEFAULT_MINIMUM_TEXT_CONTRAST,
): Color {
    val visibleGlassColor = glassColor.compositeOver(backgroundColor)
    if (contrastRatio(preferredColor, visibleGlassColor) >= minimumContrast) {
        return preferredColor
    }

    val blackContrast = contrastRatio(Color.Black, visibleGlassColor)
    val whiteContrast = contrastRatio(Color.White, visibleGlassColor)
    return if (blackContrast >= whiteContrast) Color.Black else Color.White
}

@Composable
fun ProvideLiquidGlassContentColor(
    glassColor: Color,
    preferredColor: Color = LocalContentColor.current,
    minimumContrast: Float = DEFAULT_MINIMUM_TEXT_CONTRAST,
    content: @Composable () -> Unit,
) {
    if (!LocalLiquidGlassEnabled.current) {
        content()
        return
    }
    val backgroundColor = MaterialTheme.colorScheme.background
    val contentColor = liquidGlassContentColor(
        preferredColor = preferredColor,
        glassColor = glassColor,
        backgroundColor = backgroundColor,
        minimumContrast = minimumContrast,
    )
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalLiquidGlassContrastContext provides LiquidGlassContrastContext(
            glassColor = glassColor,
            backgroundColor = backgroundColor,
            minimumContrast = minimumContrast,
        ),
    ) {
        content()
    }
}

@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape,
    color: Color,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    blurRadius: Dp = 6.dp,
    lensHeight: Dp = 0.dp,
    lensAmount: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.liquidGlass(
            enabled = LocalLiquidGlassEnabled.current,
            backdrop = LocalLiquidGlassBackdrop.current,
            shape = shape,
            surfaceColor = color,
            blurRadius = blurRadius * LocalLiquidGlassBlur.current,
            lensHeight = lensHeight,
            lensAmount = lensAmount,
            showHighlight = liquidGlassHighlightEnabled(),
        ),
        content = {
            ProvideLiquidGlassContentColor(
                glassColor = color,
                preferredColor = contentColor,
            ) {
                content()
            }
        }
    )
}

@Composable
fun liquidGlassHighlightEnabled(): Boolean =
    MaterialTheme.colorScheme.background.liquidGlassLuminance() > 0.5f

/** 默认主题：顶栏透明，让列表透出液态玻璃底栏。TG 主题：实心底栏/顶栏。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun liquidGlassTopAppBarColors(): TopAppBarColors {
    if (!LocalLiquidGlassEnabled.current) {
        return TopAppBarDefaults.topAppBarColors()
    }
    return TopAppBarDefaults.topAppBarColors(
        containerColor = Color.Transparent,
        scrolledContainerColor = Color.Transparent,
    )
}

private fun Color.liquidGlassLuminance(): Float =
    (0.2126f * red) + (0.7152f * green) + (0.0722f * blue)
