package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.OnlineGreen

/**
 * 气泡状态图标（发送中 / 已发送 / 已送达 / 已读 / 失败）。
 *
 * 动效不再在气泡布局里逐行创建动画状态（float 动画 / infinite transition）：
 * 缩放与发送中脉冲都从列表级单一驱动 [LocalBubbleMotion] 取，且只在
 * `graphicsLayer` 的绘制阶段读取——滚动时不会因为动画状态而重组。
 */
@Composable
fun MessageStatusIcon(
    status: MessageStatus,
    tint: Color = LocalSentBubbleContentSecondary.current,
) {
    // 静态目标缩放：失败略放大、发送中略缩小，其余 1f。
    val targetScale = when (status) {
        MessageStatus.FAILED -> 1.08f
        MessageStatus.SENDING -> 0.92f
        else -> 1f
    }
    val sendingPulse = LocalBubbleMotion.current?.sendingPulse
    Box(
        modifier = Modifier
            .size(MaodouDesign.Size.chatInlineIndicator)
            .graphicsLayer {
                val rawPulse = if (status == MessageStatus.SENDING) sendingPulse?.value ?: 1f else 1f
                // 与旧实现保持 0.55..1.0 的呼吸区间，避免发送中转圈完全透明闪烁。
                val pulse = if (status == MessageStatus.SENDING) 0.55f + 0.45f * rawPulse else 1f
                // 发送中随列表脉冲轻微呼吸，其余状态静态到位。
                val scale = if (status == MessageStatus.SENDING) {
                    targetScale * (0.96f + 0.04f * pulse)
                } else {
                    targetScale
                }
                scaleX = scale
                scaleY = scale
                alpha = if (status == MessageStatus.SENDING) pulse else 1f
            },
        contentAlignment = Alignment.Center
    ) {
        when (status) {
            MessageStatus.SENDING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = tint
                )
            }
            MessageStatus.SENT -> {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = stringResource(R.string.message_status_sent),
                    tint = tint,
                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                )
            }
            MessageStatus.DELIVERED -> {
                Icon(
                    imageVector = Icons.Default.DoneAll,
                    contentDescription = stringResource(R.string.message_status_delivered),
                    tint = tint,
                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                )
            }
            MessageStatus.READ -> {
                Icon(
                    imageVector = Icons.Default.DoneAll,
                    contentDescription = stringResource(R.string.message_status_read),
                    tint = OnlineGreen,
                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                )
            }
            MessageStatus.FAILED -> {
                Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = stringResource(R.string.message_status_failed),
                    tint = LocalChatPalette.current.unreadRed,
                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                )
            }
        }
    }
}
