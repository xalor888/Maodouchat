package com.maodouchat.ui.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun ShimmerChatRow(
    modifier: Modifier = Modifier
) {
    val motion = LocalMotionSettings.current
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val shimmerAlpha = if (motion.animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "chatShimmer")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = motion.duration(900)),
                repeatMode = RepeatMode.Reverse
            ),
            label = "chatShimmerAlpha"
        )
    } else {
        rememberUpdatedState(0.65f)
    }
    val fill = baseColor

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            // 无限动画的 alpha 只在 layer 里读：每帧只重画，不进组合。
            .graphicsLayer { alpha = shimmerAlpha.value }
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(fill)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(124.dp)
                        .height(15.dp)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                        .background(fill)
                )
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(11.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(fill)
                )
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                        .background(fill)
                )
                Box(
                    modifier = Modifier
                        .size(width = 22.dp, height = 16.dp)
                        .clip(CircleShape)
                        .background(fill)
                )
            }
        }
    }
}
