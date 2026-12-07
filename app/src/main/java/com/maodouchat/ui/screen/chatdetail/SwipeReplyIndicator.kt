package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import com.maodouchat.domain.messaging.MessageSwipeReplyPolicy
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary
import kotlin.math.abs

/**
 * 左滑露出的回复图标。
 *
 * 进度（位移 → 0..1）和缩放都在 `graphicsLayer` / `drawBehind` 里从 `offsetPx` 现算：
 * 组合期一次都不读动画值，弹簧回弹的每一帧只重画这一小块，不重组整行。
 * 旧写法在组合期算 `replyProgress`、把 scale 目标喂给第二个 `animateFloatAsState`、
 * 还要读位移决定图标底色——30 帧回弹实测重组 78 次。
 */
@Composable
internal fun SwipeReplyIndicator(
    offsetPx: () -> Float,
    thresholdPx: Float,
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(MaodouDesign.Size.actionButton)
            // 静止时 alpha=0 也常驻在组合里；别让读屏念一个看不见的回复按钮
            // （气泡本身已有「回复」自定义无障碍动作）。
            .semantics { hideFromAccessibility() }
            .graphicsLayer {
                val offset = offsetPx()
                alpha = MessageSwipeReplyPolicy.replyProgress(offset, thresholdPx)
                val scale = MessageSwipeReplyPolicy.replyIconScale(offset, thresholdPx)
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                val reached = abs(offsetPx()) >= thresholdPx
                drawCircle(if (reached) Primary else Primary.copy(alpha = 0.55f))
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.Reply,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
        )
    }
}
