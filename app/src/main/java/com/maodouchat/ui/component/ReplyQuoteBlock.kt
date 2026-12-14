package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.TextHint

/**
 * 回复引用块：左侧强调竖线 + 作者名 + 最多两行原文。
 * 自己（深色）与对方（浅色）气泡分别取对应内容色，保证两侧对比度。
 * 点击整块回跳原消息（由调用方决定是否可点）。
 */
@Composable
internal fun ReplyQuoteBlock(
    preview: ReplyPreview,
    isOwnMessage: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalChatPalette.current
    val primaryText = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface
    val secondaryText = if (isOwnMessage) LocalSentBubbleContentSecondary.current else TextHint
    val containerColor = if (isOwnMessage) {
        // 与气泡本体同透明度：0.55 的底色叠在浅色会话背景上会接近白绿，
        // 白色作者/摘要文字对比度不足；0.9 与发送气泡一致，白字可读。
        LocalChatBubbleColor.current.copy(alpha = 0.9f)
    } else {
        palette.chatInputBackground
    }
    // 至少 7 色稳定哈希：同一发送者始终同色，且按引用块底色保证 WCAG 对比度。
    val accent = telegramSenderAccent(
        senderId = preview.senderName,
        senderName = preview.senderName,
        bubbleBg = containerColor,
    )
    val quoteDescription = if (preview.senderName.isBlank()) {
        preview.preview
    } else {
        stringResource(R.string.message_reply_preview, preview.senderName, preview.preview)
    }
    Row(
        modifier = modifier
            .height(IntrinsicSize.Min)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(MaodouDesign.Radius.xs))
            .background(accent.copy(alpha = 0.12f))
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = quoteDescription }
            .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(MaodouDesign.Stroke.actionProgress)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(accent)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        Column {
            if (preview.senderName.isNotBlank()) {
                Text(
                    text = preview.senderName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = preview.preview,
                style = MaterialTheme.typography.bodySmall,
                color = secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
