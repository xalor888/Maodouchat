package com.maodouchat.ui.screen.chatdetail

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch
import java.util.Date

@Composable
internal fun ChatDetailTopicMessageList(
    messages: List<Message>,
    directAssignedMessageIds: Set<String>,
    currentUserId: String,
    listState: LazyListState,
    entryFirstUnreadId: String?,
    entryUnreadCount: Int,
    liveUnreadCount: Int,
    isNearBottom: Boolean,
    canSendInTopic: Boolean,
    resolveSenderName: (Message) -> String?,
    canUnassignMessage: (Message) -> Boolean,
    onJumpToMessage: (String) -> Unit,
    onUnassignMessage: (String) -> Unit,
    onRetryMessage: ((String) -> Unit)?,
    onMarkRead: ((messageId: String?, timestampMs: Long, clearSuppress: Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    highlightedMessageId: String? = null,
) {
    val palette = LocalChatPalette.current
    if (messages.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.padding(horizontal = MaodouDesign.Spacing.xl),
        ) {
            Text(
                text = stringResource(R.string.chat_topic_view_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textHint,
            )
        }
        return
    }

    val context = LocalContext.current
    val resources = LocalResources.current
    val scrollScope = rememberCoroutineScope()
    val encryptedLabel = stringResource(R.string.message_preview_encrypted)
    val youLabel = stringResource(R.string.chat_message_info_you)
    val mediaLabel: (MessageType) -> String = { type ->
        forwardPreviewText(type)?.let { preview ->
            resources.getString(chatMessagePreviewTextResId(preview))
        } ?: encryptedLabel
    }
    val timeFormatter = remember(context) { DateFormat.getTimeFormat(context) }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = MaodouDesign.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            itemsIndexed(messages, key = { _, message -> message.id }) { _, message ->
                val isDirect = message.id in directAssignedMessageIds
                val isReply = !message.parsedMeta().replyToId.isNullOrBlank()
                val isOwnFailed = message.senderId == currentUserId && message.status == MessageStatus.FAILED
                val senderName = if (message.senderId == currentUserId) {
                    youLabel
                } else {
                    resolveSenderName(message).orEmpty()
                }
                val preview = MessagePreviewText.replyOrQuote(
                    message = message,
                    mediaLabel = mediaLabel,
                    encryptedPlaceholder = encryptedLabel,
                )
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                    if (entryFirstUnreadId != null && message.id == entryFirstUnreadId && entryUnreadCount > 0) {
                        TopicUnreadDivider(count = entryUnreadCount)
                    }
                    TopicMessageCard(
                        senderName = senderName,
                        timeText = if (message.timestamp > 0L) timeFormatter.format(Date(message.timestamp)) else "",
                        preview = preview,
                        status = message.status,
                        isInheritedReply = isReply && !isDirect,
                        isHighlighted = highlightedMessageId == message.id,
                        canUnassign = isDirect && canUnassignMessage(message),
                        canRetry = isOwnFailed && onRetryMessage != null && canSendInTopic,
                        onClick = { onJumpToMessage(message.id) },
                        onUnassign = { onUnassignMessage(message.id) },
                        onRetry = { onRetryMessage?.invoke(message.id) },
                    )
                }
            }
        }
        if (!isNearBottom && messages.isNotEmpty()) {
            TopicJumpToLatestButton(
                liveUnreadCount = liveUnreadCount,
                onClick = {
                    scrollScope.launch {
                        listState.animateScrollToItem(messages.lastIndex)
                        val latestConfirmed = messages.lastConfirmedTopicMessage()
                        onMarkRead?.invoke(latestConfirmed?.id, latestConfirmed?.timestamp ?: 0L, true)
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = MaodouDesign.Spacing.md, bottom = MaodouDesign.Spacing.md),
            )
        }
    }
}

@Composable
private fun TopicJumpToLatestButton(
    liveUnreadCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val jumpToLatestCd = stringResource(R.string.chat_topic_jump_to_latest)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = MaodouDesign.Elevation.floating,
        shadowElevation = MaodouDesign.Elevation.floating,
        modifier = modifier.semantics {
            contentDescription = jumpToLatestCd
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.sm,
                vertical = MaodouDesign.Spacing.xs,
            ),
        ) {
            if (liveUnreadCount > 0) {
                TopicUnreadCountPill(count = liveUnreadCount)
            }
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
        }
    }
}

@Composable
private fun TopicUnreadDivider(count: Int) {
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xs),
    ) {
        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        Text(
            text = pluralStringResource(R.plurals.chat_topic_unread_divider, count, count),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clip(CircleShape)
                .background(palette.systemMessageBackground)
                .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xxs),
        )
        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    }
}

@Composable
private fun TopicMessageCard(
    senderName: String,
    timeText: String,
    preview: String,
    status: MessageStatus = MessageStatus.SENT,
    isInheritedReply: Boolean,
    isHighlighted: Boolean = false,
    canUnassign: Boolean,
    canRetry: Boolean = false,
    onClick: () -> Unit,
    onUnassign: () -> Unit,
    onRetry: () -> Unit = {},
) {
    val palette = LocalChatPalette.current
    val focusedMessageCd = stringResource(R.string.chat_topic_focused_message_cd)
    val cardShape = RoundedCornerShape(MaodouDesign.Radius.control)
    val cardBackground = if (isHighlighted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        palette.chatBubbleReceived
    }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardBackground)
            .then(
                if (isHighlighted) {
                    Modifier
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), cardShape)
                        .semantics { stateDescription = focusedMessageCd }
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
    ) {
        if (isInheritedReply) {
            Icon(
                imageVector = Icons.Outlined.SubdirectoryArrowRight,
                contentDescription = stringResource(R.string.chat_topic_inherited_reply_cd),
                tint = palette.textHint,
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.xxs)
                    .size(MaodouDesign.Size.iconSmall),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                if (senderName.isNotBlank()) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (timeText.isNotBlank()) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textHint,
                    )
                }
                when (status) {
                    MessageStatus.SENDING -> Text(
                        text = stringResource(R.string.chat_topic_message_sending),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textHint,
                    )
                    MessageStatus.FAILED -> Text(
                        text = stringResource(R.string.chat_topic_message_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Unit
                }
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (canRetry) {
            IconButton(
                onClick = onRetry,
                modifier = Modifier.size(MaodouDesign.Size.controlDense),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.chat_topic_retry_send),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                )
            }
        }
        if (canUnassign) {
            IconButton(
                onClick = onUnassign,
                modifier = Modifier.size(MaodouDesign.Size.controlDense),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.chat_topic_remove_from_topic),
                    tint = palette.textHint,
                    modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                )
            }
        }
    }
}
