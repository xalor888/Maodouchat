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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun ShimmerContactRow(
    modifier: Modifier = Modifier
) {
    val motion = LocalMotionSettings.current
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val alpha = if (motion.animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "contactShimmer")
        val animated by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = motion.duration(900)),
                repeatMode = RepeatMode.Reverse
            ),
            label = "contactShimmerAlpha"
        )
        animated
    } else {
        0.65f
    }
    val fill = baseColor.copy(alpha = alpha)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(fill)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column {
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                    .background(fill)
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(fill)
            )
        }
    }
}
