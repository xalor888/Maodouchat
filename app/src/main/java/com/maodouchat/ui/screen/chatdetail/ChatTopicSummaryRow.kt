package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicSummary
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Date

@Composable
internal fun TopicSummaryRow(
    summary: ChatTopicSummary,
    canManageTopics: Boolean,
    isBusy: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleClosed: () -> Unit,
    onDelete: () -> Unit,
    onMarkRead: (() -> Unit)? = null,
    onMarkUnread: (() -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val topic = summary.topic
    val displayTimestampMs = summary.latestTimestampMs ?: topic.updatedAtMs.takeIf { it > 0L }
    val timeLabel = remember(displayTimestampMs, context) {
        formatTopicTimestamp(context, displayTimestampMs)
    }
    val hasReadAction = if (summary.hasUnread) onMarkRead != null else onMarkUnread != null
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .clickable(onClick = onOpen)
            .padding(vertical = MaodouDesign.Spacing.sm),
    ) {
        TopicSummaryAvatar(
            iconEmoji = topic.iconEmoji,
            hasUnread = summary.hasUnread,
            isClosed = topic.isClosed,
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = topic.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (summary.hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (topic.isPinned) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = stringResource(R.string.chat_topic_pinned_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                    )
                }
                if (topic.isClosed) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = stringResource(R.string.chat_topic_closed_badge),
                        tint = palette.textHint,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (timeLabel.isNotBlank()) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (summary.hasUnread) MaterialTheme.colorScheme.primary else palette.textHint,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = topicSummarySubtitle(summary),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (summary.hasUnread) FontWeight.Medium else FontWeight.Normal,
                    color = if (summary.hasUnread) MaterialTheme.colorScheme.onSurface else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    summary.unreadCount > 0 -> TopicUnreadCountPill(count = summary.unreadCount)
                    summary.isMarkedUnread -> TopicUnreadDot()
                }
            }
            if (!summary.latestMessagePreview.isNullOrBlank() && summary.messageCount > 0) {
                Text(
                    text = pluralStringResource(
                        R.plurals.chat_topic_message_count,
                        summary.messageCount,
                        summary.messageCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textHint,
                )
            }
        }
        if (canManageTopics || hasReadAction) {
            TopicSummaryMenu(
                topic = topic,
                hasUnread = summary.hasUnread,
                canManageTopics = canManageTopics,
                hasReadAction = hasReadAction,
                isBusy = isBusy,
                onMarkRead = onMarkRead,
                onMarkUnread = onMarkUnread,
                onTogglePin = onTogglePin,
                onToggleClosed = onToggleClosed,
                onEdit = onEdit,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun TopicSummaryAvatar(
    iconEmoji: String,
    hasUnread: Boolean,
    isClosed: Boolean,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(MaodouDesign.Size.controlTile)
            .clip(CircleShape)
            .background(
                when {
                    hasUnread -> MaterialTheme.colorScheme.primaryContainer
                    isClosed -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                },
            ),
    ) {
        Text(
            text = iconEmoji,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun TopicSummaryMenu(
    topic: ChatTopic,
    hasUnread: Boolean,
    canManageTopics: Boolean,
    hasReadAction: Boolean,
    isBusy: Boolean,
    onMarkRead: (() -> Unit)?,
    onMarkUnread: (() -> Unit)?,
    onTogglePin: () -> Unit,
    onToggleClosed: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalChatPalette.current
    var showMenu by remember(topic.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { showMenu = true }, enabled = !isBusy) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = stringResource(R.string.chat_more),
                tint = palette.textSecondary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
        }
        DropdownMenu(
            expanded = showMenu,
            onDismissRequest = { showMenu = false },
        ) {
            when {
                hasUnread && onMarkRead != null -> TopicMenuItem(
                    label = stringResource(R.string.chat_topic_mark_read),
                    icon = Icons.Outlined.MarkChatRead,
                    onClick = {
                        showMenu = false
                        onMarkRead()
                    },
                )
                !hasUnread && onMarkUnread != null -> TopicMenuItem(
                    label = stringResource(R.string.chat_topic_mark_unread),
                    icon = Icons.Outlined.MarkChatUnread,
                    onClick = {
                        showMenu = false
                        onMarkUnread()
                    },
                )
            }
            if (hasReadAction && canManageTopics) {
                HorizontalDivider(color = palette.divider)
            }
            if (canManageTopics) {
                TopicMenuItem(
                    label = stringResource(
                        if (topic.isPinned) R.string.chat_topic_unpin else R.string.chat_topic_pin,
                    ),
                    icon = Icons.Outlined.PushPin,
                    onClick = {
                        showMenu = false
                        onTogglePin()
                    },
                )
                TopicMenuItem(
                    label = stringResource(
                        if (topic.isClosed) R.string.chat_topic_reopen else R.string.chat_topic_close,
                    ),
                    icon = if (topic.isClosed) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                    onClick = {
                        showMenu = false
                        onToggleClosed()
                    },
                )
                TopicMenuItem(
                    label = stringResource(R.string.chat_topic_edit),
                    icon = Icons.Outlined.Edit,
                    onClick = {
                        showMenu = false
                        onEdit()
                    },
                )
                TopicMenuItem(
                    label = stringResource(R.string.chat_topic_delete),
                    icon = Icons.Outlined.DeleteOutline,
                    isDestructive = true,
                    onClick = {
                        showMenu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun TopicMenuItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
) {
    val textColor = if (isDestructive) MaterialTheme.colorScheme.error else Color.Unspecified
    val iconTint = if (isDestructive) MaterialTheme.colorScheme.error else LocalContentColor.current
    DropdownMenuItem(
        text = { Text(text = label, color = textColor) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun topicSummarySubtitle(summary: ChatTopicSummary): String {
    val preview = summary.latestMessagePreview
    return when {
        !preview.isNullOrBlank() -> preview
        summary.messageCount > 0 -> pluralStringResource(
            R.plurals.chat_topic_message_count,
            summary.messageCount,
            summary.messageCount,
        )
        summary.isMarkedUnread -> stringResource(R.string.chat_topic_marked_unread_label)
        else -> stringResource(R.string.chat_topic_no_messages)
    }
}

private fun formatTopicTimestamp(context: Context, timestampMs: Long?): String =
    timestampMs?.let { ts ->
        if (DateUtils.isToday(ts)) {
            DateFormat.getTimeFormat(context).format(Date(ts))
        } else {
            DateFormat.getDateFormat(context).format(Date(ts))
        }
    }.orEmpty()
