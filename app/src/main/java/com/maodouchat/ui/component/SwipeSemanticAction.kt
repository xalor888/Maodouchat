package com.maodouchat.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 滑动动作块：进度/高亮用 lambda 传入，只在 draw / graphicsLayer 的 lambda 里读
 * 滑动偏移，避免弹簧动画逐帧重组。
 */
@Composable
internal fun SwipeSemanticAction(
    width: Dp,
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    progress: () -> Float,
    highlight: () -> Boolean = { false },
    onClick: () -> Unit
) {
    val latestProgress by rememberUpdatedState(progress)
    val latestHighlight by rememberUpdatedState(highlight)
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            .drawBehind {
                drawRect(
                    if (latestHighlight()) {
                        containerColor.copy(alpha = 0.90f)
                    } else {
                        containerColor
                    }
                )
            }
            .clickable(onClick = {
                if (latestProgress().coerceIn(0f, 1f) > 0.3f) onClick()
            })
            .padding(horizontal = MaodouDesign.Spacing.xs)
            .graphicsLayer {
                val alpha = latestProgress().coerceIn(0f, 1f)
                val scale = 0.78f + 0.22f * alpha
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(21.dp)
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.dense))
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
