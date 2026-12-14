package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.glassSurface
import com.maodouchat.ui.theme.shouldSkipBackdropSampling

/**
 * Murexide 聊天页顶栏：状态栏下三块悬浮玻璃（返回 / 标题 / 操作）。
 */
@Composable
fun FloatingGlassTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    showOverlay: Boolean = true,
    consumeStatusBars: Boolean = true,
    /** 0 = 列表顶部透明，1 = 滚动后的玻璃底；只影响绘制 alpha。 */
    scrollProgress: Float = 1f,
) {
    val progress = scrollProgress.coerceIn(0f, 1f)
    val liquidGlassEnabled = LocalLiquidGlassEnabled.current
    val liquidGlassBlur = LocalLiquidGlassBlur.current
    val liquidBackdrop = LocalLiquidGlassBackdrop.current
    val controlSize = MaodouDesign.Size.buttonHeight
    val buttonShape = CircleShape
    val topBarColor = MaterialTheme.colorScheme.surface
    if (!liquidGlassEnabled) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .then(if (consumeStatusBars) Modifier.statusBarsPadding() else Modifier)
                .shadow(MaodouDesign.Elevation.subtle)
                .background(topBarColor.copy(alpha = 0.12f + 0.88f * progress))
                .padding(horizontal = MaodouDesign.Spacing.xs, vertical = MaodouDesign.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                Box(modifier = Modifier.size(controlSize), contentAlignment = Alignment.Center) {
                    navigationIcon()
                }
            }
            Box(
                modifier = Modifier.weight(1f).height(controlSize),
                contentAlignment = Alignment.CenterStart,
            ) {
                title()
            }
            if (actions != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    actions()
                }
            }
        }
        return
    }

    val backdrop = liquidBackdrop
    val glassSurfaceColor = topBarColor.copy(alpha = 0.10f + 0.68f * progress)
    // 顶栏本身可能就画在某个 layerBackdrop 采样层里（例如嵌套页面），对祖先层采样会递归。
    val skipSampling = shouldSkipBackdropSampling(backdrop)

    fun Modifier.glassControl(shape: Shape): Modifier =
        if (backdrop != null && !skipSampling) {
            drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    vibrancy()
                    blur(1.dp.toPx() * liquidGlassBlur)
                    lens(16.dp.toPx(), 32.dp.toPx())
                },
                onDrawSurface = { drawRect(glassSurfaceColor) },
            )
        } else {
            shadow(MaodouDesign.Elevation.card, shape).clip(shape)
                .background(topBarColor.copy(alpha = 0.18f + 0.74f * progress), shape)
        }

    Box(modifier = modifier.fillMaxWidth()) {
        if (showOverlay) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                topBarColor.copy(alpha = 0.8f * progress),
                                topBarColor.copy(alpha = 0.6f * progress),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (consumeStatusBars) Modifier.statusBarsPadding() else Modifier)
                .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        ) {
            if (navigationIcon != null) {
                Box(
                    modifier = Modifier
                        .size(controlSize)
                        .glassControl(buttonShape),
                    contentAlignment = Alignment.Center,
                ) {
                    navigationIcon()
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(controlSize)
                    .glassControl(RoundedCornerShape(MaodouDesign.Radius.sheet)),
                contentAlignment = Alignment.CenterStart,
            ) {
                title()
            }
            if (actions != null) {
                Row(
                    modifier = Modifier
                        .height(controlSize)
                        .glassControl(buttonShape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    actions()
                }
            }
        }
    }
}

/**
 * M3 Collapsing Large Title TopAppBar with progressive Liquid Glass surface on scroll.
 * Expands as a generous Large Title at rest and contracts cleanly with backdrop blur when scrolled.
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
    val liquidGlassEnabled = LocalLiquidGlassEnabled.current
    val liquidGlassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (liquidGlassEnabled) LocalLiquidGlassBackdrop.current else null
    val collapsedFraction = scrollBehavior.state.collapsedFraction.coerceIn(0f, 1f)
    val baseBg = MaterialTheme.colorScheme.background
    val scrolledContainer = MaterialTheme.colorScheme.surfaceContainer

    val surfaceModifier = when {
        backdrop != null && collapsedFraction > 0.04f -> {
            val glassTint = scrolledContainer.copy(alpha = 0.55f + 0.25f * collapsedFraction)
            Modifier.glassSurface(
                backdrop = backdrop,
                shape = RectangleShape,
                tint = glassTint,
                blurRadius = 8.dp * collapsedFraction * liquidGlassBlur,
                fallbackTint = scrolledContainer.copy(alpha = 0.94f * collapsedFraction),
            )
        }
        collapsedFraction > 0.04f -> {
            Modifier.background(scrolledContainer.copy(alpha = 0.94f * collapsedFraction))
        }
        else -> Modifier.background(baseBg)
    }

    val titleSize = lerp(26.sp, 19.sp, collapsedFraction)
    Column(modifier = modifier.fillMaxWidth().then(surfaceModifier)) {
        LargeTopAppBar(
            scrollBehavior = scrollBehavior,
            navigationIcon = navigationIcon,
            actions = actions,
            collapsedHeight = MaodouDesign.Size.topBarCollapsedHeight,
            expandedHeight = 104.dp,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                ) {
                    Text(
                        text = title,
                        fontSize = titleSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        )
        if (bottomContent != null) {
            bottomContent()
        }
        if (collapsedFraction > 0.08f) {
            HorizontalDivider(
                thickness = MaodouDesign.Stroke.hairline,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f * collapsedFraction)
            )
        }
    }
}
