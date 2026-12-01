package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.UnreadRed

@Composable
internal fun BubbleSenderHeader(
    senderName: String,
    modifier: Modifier = Modifier,
    senderId: String = "",
    senderRole: String? = null,
    senderCustomTitle: String? = null,
    bubbleBg: Color,
    onSenderClick: (() -> Unit)? = null,
) {
    if (senderName.isBlank()) return
    val nameColor = telegramSenderAccent(senderId, senderName, bubbleBg)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        modifier = modifier
            .then(if (onSenderClick != null) Modifier.clickable(onClick = onSenderClick) else Modifier)
            .padding(bottom = MaodouDesign.Spacing.dense),
    ) {
        Text(
            text = senderName,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = nameColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (!senderCustomTitle.isNullOrBlank()) {
            Text(
                text = senderCustomTitle,
                style = MaterialTheme.typography.labelSmall,
                color = nameColor.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val normalizedRole = senderRole?.uppercase()
        if (normalizedRole == "OWNER" || normalizedRole == "ADMIN") {
            val (badgeBg, badgeFg) = roleBadgeColors(normalizedRole)
            val label = stringResource(
                if (normalizedRole == "OWNER") R.string.chat_role_owner else R.string.chat_role_admin
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = badgeFg,
                modifier = Modifier
                    .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                    .background(badgeBg)
                    .padding(horizontal = MaodouDesign.Spacing.iconGap, vertical = MaodouDesign.Spacing.bubbleBadgeInset),
            )
        }
    }
}

@Composable
internal fun BubbleForwardedHeader(
    forwardedFrom: String,
    tokens: BubblePaletteColors,
    modifier: Modifier = Modifier,
) {
    val label = if (forwardedFrom.isBlank()) {
        stringResource(R.string.chat_forwarded)
    } else {
        stringResource(R.string.message_forwarded_from, forwardedFrom)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        modifier = modifier.padding(bottom = MaodouDesign.Spacing.xs),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.Reply,
            contentDescription = null,
            tint = tokens.accentColor,
            modifier = Modifier.size(MaodouDesign.Size.chatPinIcon),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontStyle = FontStyle.Italic,
            color = tokens.accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun BubbleReplyQuoteBlock(
    quotedSender: String,
    quotedPreview: String,
    tokens: BubblePaletteColors,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    if (quotedPreview.isBlank() && quotedSender.isBlank()) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = MaodouDesign.Spacing.tight)
            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
            .background(tokens.quoteBackground)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.tight),
    ) {
        Box(
            modifier = Modifier
                .width(MaodouDesign.Size.actionProgressWidth)
                .heightIn(min = MaodouDesign.Size.iconWide)
                .clip(RoundedCornerShape(MaodouDesign.Radius.xxs))
                .background(tokens.accentColor),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            if (quotedSender.isNotBlank()) {
                Text(
                    text = quotedSender,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = quotedPreview,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun BubbleFooterMetaRow(
    timestampMs: Long,
    status: MessageStatus,
    isOwnMessage: Boolean,
    showStatusIcon: Boolean,
    tokens: BubblePaletteColors,
    modifier: Modifier = Modifier,
    editedAt: Long? = null,
    isStarred: Boolean = false,
    isSilent: Boolean = false,
    expiresAt: Long? = null,
    readByCount: Int = 0,
    isGroup: Boolean = false,
    onReadReceiptsClick: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        modifier = modifier,
    ) {
        if (isSilent) {
            Icon(
                imageVector = Icons.Filled.NotificationsOff,
                contentDescription = stringResource(R.string.chat_silent_active),
                tint = tokens.secondaryText,
                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
            )
        }
        if (isStarred) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = stringResource(R.string.chat_star),
                tint = ensureAccessibleForeground(
                    preferred = Color(0xFFF59E0B),
                    background = tokens.containerColor,
                    isDarkBackground = tokens.isDarkContainer,
                ),
                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
            )
        }
        if (editedAt != null) {
            Text(
                text = stringResource(R.string.message_edited),
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = tokens.secondaryText,
            )
        }
        DisappearCountdownLabel(expiresAt = expiresAt, isOwnMessage = isOwnMessage)
        Text(
            text = ChatDateDisplay.formatHourMinute(timestampMs),
            style = MaterialTheme.typography.labelSmall,
            color = if (status == MessageStatus.FAILED && isOwnMessage) {
                ensureAccessibleForeground(UnreadRed, tokens.containerColor, tokens.isDarkContainer)
            } else {
                tokens.secondaryText
            },
        )
        if (isGroup && isOwnMessage && readByCount > 0 && onReadReceiptsClick != null) {
            Text(
                text = stringResource(R.string.chat_read_by_count, readByCount),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.accentColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                    .clickable(onClick = onReadReceiptsClick)
                    .padding(horizontal = MaodouDesign.Spacing.xs, vertical = MaodouDesign.Spacing.bubbleBadgeInset),
            )
        }
        if (isOwnMessage && showStatusIcon) {
            val statusTint = when (status) {
                MessageStatus.READ -> tokens.accentColor
                MessageStatus.FAILED -> ensureAccessibleForeground(UnreadRed, tokens.containerColor, tokens.isDarkContainer)
                else -> tokens.secondaryText
            }
            MessageStatusIcon(status = status, tint = statusTint)
        }
    }
}

internal fun resolveQuotedPreviewText(target: Message?): String {
    if (target == null) return ""
    return MessagePreviewText.replyOrQuote(
        message = target,
        mediaLabel = { type -> quotedMediaLabel(target, type) },
        encryptedPlaceholder = "[Encrypted]",
    )
}

private fun quotedMediaLabel(target: Message, type: MessageType): String = when (type) {
    MessageType.IMAGE -> "[Image]"
    MessageType.GIF -> "[GIF]"
    MessageType.VIDEO -> "[Video]"
    MessageType.VOICE -> "[Voice]"
    MessageType.FILE -> target.parsedMeta().fileName ?: "[File]"
    MessageType.LOCATION -> "[Location]"
    MessageType.STICKER -> "[Sticker]"
    else -> "[Message]"
}
