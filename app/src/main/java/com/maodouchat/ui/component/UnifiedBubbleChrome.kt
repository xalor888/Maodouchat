package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.ui.theme.MaodouDesign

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
    isOwnMessage: Boolean,
    modifier: Modifier = Modifier,
    tokens: BubblePaletteColors? = null,
) {
    val resolvedTokens = tokens ?: rememberBubblePaletteColors(isOwnMessage)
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
            tint = resolvedTokens.accentColor,
            modifier = Modifier.size(MaodouDesign.Size.chatPinIcon),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontStyle = FontStyle.Italic,
            color = resolvedTokens.accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun BubbleReplyQuoteBlock(
    quotedSender: String,
    quotedPreview: String,
    isOwnMessage: Boolean,
    modifier: Modifier = Modifier,
    tokens: BubblePaletteColors? = null,
    onClick: (() -> Unit)? = null,
) {
    if (quotedPreview.isBlank() && quotedSender.isBlank()) return
    val resolvedTokens = tokens ?: rememberBubblePaletteColors(isOwnMessage)
    val quoteDescription = if (quotedSender.isBlank()) {
        quotedPreview
    } else {
        stringResource(R.string.message_reply_preview, quotedSender, quotedPreview)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(bottom = MaodouDesign.Spacing.tight)
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
            .background(resolvedTokens.quoteBackground)
            .semantics(mergeDescendants = true) { contentDescription = quoteDescription }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.tight),
    ) {
        Box(
            modifier = Modifier
                .width(MaodouDesign.Size.actionProgressWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(MaodouDesign.Radius.xxs))
                .background(resolvedTokens.accentColor),
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            if (quotedSender.isNotBlank()) {
                Text(
                    text = quotedSender,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = resolvedTokens.accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = quotedPreview,
                style = MaterialTheme.typography.bodySmall,
                color = resolvedTokens.secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal inline fun BubbleFooterMetaRow(
    timestampMs: Long,
    status: MessageStatus,
    isOwnMessage: Boolean,
    showStatusIcon: Boolean,
    modifier: Modifier = Modifier,
    tokens: BubblePaletteColors? = null,
    editedAt: Long? = null,
    isStarred: Boolean = false,
    isSilent: Boolean = false,
    expiresAt: Long? = null,
    readByCount: Int = 0,
    isGroup: Boolean = false,
    noinline onReadReceiptsClick: (() -> Unit)? = null,
    /** 文本气泡把时间内嵌在正文行尾时置 false，避免重复。 */
    showTimestamp: Boolean = true,
    /** 点状态图标（重试/阅读详情）；为空时图标不可点。 */
    noinline onStatusClick: (() -> Unit)? = null,
    /** 语音等类型的时间前附加内容（时长、未播红点）。 */
    noinline leading: (@Composable RowScope.() -> Unit)? = null,
    /** 状态图标之前附加的尾部控件（倍速、听筒切换）；可含 weight 占位。 */
    noinline trailing: (@Composable RowScope.() -> Unit)? = null,
    /** 贴纸/位置等没有气泡底色的行：状态行取中性（对方气泡）次级文字色。 */
    neutralTint: Boolean = false,
    /** 媒体右下角深色遮罩上的倒计时始终用浅色字（与旧实现一致）。 */
    countdownAsOwn: Boolean = false,
    /** 回复话题串：该根消息的直接回复条数（0 = 不显示徽章）。 */
    replyCount: Int = 0,
) {
    val resolvedTokens = tokens ?: rememberBubblePaletteColors(if (neutralTint) false else isOwnMessage)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        modifier = modifier,
    ) {
        if (replyCount > 0) {
            ReplyCountBadge(count = replyCount, isOwnMessage = isOwnMessage)
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        }
        leading?.invoke(this)
        if (isSilent) {
            Icon(
                imageVector = Icons.Filled.NotificationsOff,
                contentDescription = stringResource(R.string.chat_silent_active),
                tint = resolvedTokens.secondaryText,
                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
            )
        }
        if (isStarred) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = stringResource(R.string.chat_star),
                tint = ensureAccessibleForeground(
                    preferred = Color(0xFFF59E0B),
                    background = resolvedTokens.containerColor,
                    isDarkBackground = resolvedTokens.isDarkContainer,
                ),
                modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
            )
        }
        if (editedAt != null) {
            Text(
                text = stringResource(R.string.message_edited),
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = resolvedTokens.secondaryText,
            )
        }
        // 条件调用：没有倒计时的消息不为它付一个冷组合 scope（§12）。
        if (hasDisappearCountdown(expiresAt)) {
            DisappearCountdownLabel(expiresAt = expiresAt, isOwnMessage = isOwnMessage || countdownAsOwn)
        }
        if (showTimestamp) {
            Text(
                text = ChatDateDisplay.formatHourMinute(timestampMs),
                style = MaterialTheme.typography.labelSmall,
                color = if (status == MessageStatus.FAILED && isOwnMessage) {
                    ensureAccessibleForeground(MaterialTheme.colorScheme.error, resolvedTokens.containerColor, resolvedTokens.isDarkContainer)
                } else {
                    resolvedTokens.secondaryText
                },
            )
        }
        if (isGroup && isOwnMessage && readByCount > 0 && onReadReceiptsClick != null) {
            Text(
                text = stringResource(R.string.chat_read_by_count, readByCount),
                style = MaterialTheme.typography.labelSmall,
                color = resolvedTokens.accentColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                    .clickable(onClick = onReadReceiptsClick)
                    .padding(horizontal = MaodouDesign.Spacing.xs, vertical = MaodouDesign.Spacing.bubbleBadgeInset),
            )
        }
        trailing?.invoke(this)
        if (isOwnMessage && showStatusIcon) {
            val statusTint = when (status) {
                MessageStatus.READ -> resolvedTokens.accentColor
                MessageStatus.FAILED -> ensureAccessibleForeground(MaterialTheme.colorScheme.error, resolvedTokens.containerColor, resolvedTokens.isDarkContainer)
                else -> resolvedTokens.secondaryText
            }
            if (onStatusClick != null) {
                Box(modifier = Modifier.clickable(onClick = onStatusClick)) {
                    MessageStatusIcon(status = status, tint = statusTint)
                }
            } else {
                MessageStatusIcon(status = status, tint = statusTint)
            }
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
