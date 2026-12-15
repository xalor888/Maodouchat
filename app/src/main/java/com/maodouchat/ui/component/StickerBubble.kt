package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ReplyPreview

// ─── StickerBubble ───
@Composable
internal fun StickerBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String?,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)?,
    currentUserId: String?,
    onReactionClick: ((String) -> Unit)? = null,
    /** 1.70：点击已读状态图标打开阅读详情。 */
    onStatusClick: ((Message) -> Unit)? = null,
    showStatusIcon: Boolean = true,
    /** 统一引用块：与文本气泡共用 UnifiedBubbleChrome。 */
    replyToPreview: ReplyPreview? = null,
    onReplyPreviewClick: ((Message) -> Unit)? = null,
    /** 行级单一入场进度（0..1）；无该驱动的调用点退回静态 1f。 */
    entryProgress: (() -> Float)? = null,
) {
    // 入场缩放复用行级单一入场 Animatable（由 ChatMessageRow 传入），
    // 不再为每个贴纸新建逐行动画状态；值只在 graphicsLayer 绘制阶段读。
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOwnMessage) {
            if (showAvatar) Avatar(name = senderName ?: "?", size = AvatarSize.SM, modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs))
            else Spacer(modifier = Modifier.width(MaodouDesign.Size.avatarSmall))
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        }
        Column(
            horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start,
            modifier = Modifier.captureBubbleBounds(onBoundsMeasured)
        ) {
            if (replyToPreview != null) {
                BubbleReplyQuoteBlock(
                    quotedSender = replyToPreview.senderName,
                    quotedPreview = replyToPreview.preview,
                    // 贴纸没有气泡底色，取中性（对方气泡）次级文字色，避免浅色会话下白字不可见。
                    isOwnMessage = false,
                    onClick = onReplyPreviewClick?.let { click -> { click(message) } },
                )
            }
            Text(
                text = presentation.body,
                fontSize = 72.sp,
                lineHeight = 78.sp,
                modifier = Modifier.graphicsLayer {
                    val progress = entryProgress?.invoke() ?: 1f
                    val scale = 0.55f + 0.45f * progress
                    scaleX = scale
                    scaleY = scale
                }
            )
            BubbleFooterMetaRow(
                timestampMs = message.timestamp,
                status = message.status,
                isOwnMessage = isOwnMessage,
                showStatusIcon = showStatusIcon,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.xs),
                expiresAt = message.expiresAt,
                onStatusClick = onStatusClick?.let { click -> { click(message) } },
                neutralTint = true,
            )
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}
