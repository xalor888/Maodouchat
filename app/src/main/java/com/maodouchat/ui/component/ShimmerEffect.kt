package com.maodouchat.ui.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment.Companion.CenterVertically
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.ShimmerLight
import com.maodouchat.ui.theme.MaodouDesign

// 骨架屏占位块，动画开关跟随系统设置。
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 4.dp
) {
    val motion = LocalMotionSettings.current
    val baseColor = ShimmerLight
    val highlightColor = ShimmerLight.copy(alpha = 0.4f)

    if (motion.animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "shimmer")
        val shimmerAlpha = transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = motion.duration(900)),
                repeatMode = RepeatMode.Reverse
            ),
            label = "shimmerAlpha"
        )
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                // 无限动画的 alpha 只在 layer 里读：每帧只重画，不进组合。
                .graphicsLayer { alpha = shimmerAlpha.value }
                .background(baseColor)
        )
    } else {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(baseColor.copy(alpha = 0.5f))
        )
    }
}

@Composable
fun ShimmerPostCard(
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(MaodouDesign.Spacing.lg)
    ) {
        Row(verticalAlignment = CenterVertically) {
            ShimmerBox(modifier = Modifier.size(MaodouDesign.Size.controlTile), cornerRadius = MaodouDesign.Radius.lg)
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Column {
                ShimmerBox(modifier = Modifier.width(100.dp).height(MaodouDesign.Spacing.md))
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                ShimmerBox(modifier = Modifier.width(60.dp).height(MaodouDesign.Spacing.compact))
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(14.dp))
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
        ShimmerBox(modifier = Modifier.fillMaxWidth(0.85f).height(14.dp))
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(180.dp), cornerRadius = MaodouDesign.Radius.control)
    }
}
