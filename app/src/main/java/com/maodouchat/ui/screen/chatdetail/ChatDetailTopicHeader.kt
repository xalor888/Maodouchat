package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChatDetailTopicHeader(
    topic: ChatTopic,
    messageCount: Int,
    hasUnreadNow: Boolean,
    canManageTopics: Boolean,
    onClose: () -> Unit,
    onEditTopic: (ChatTopic) -> Unit,
    onMarkReadClick: (() -> Unit)?,
    onMarkUnread: (() -> Unit)?,
) {
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs),
    ) {
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.common_back),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconMedium),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                Text(
                    text = "${topic.iconEmoji} ${topic.title}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (topic.isClosed) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = stringResource(R.string.chat_topic_closed_badge),
                        tint = palette.textHint,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                    )
                }
            }
            Text(
                text = pluralStringResource(
                    R.plurals.chat_topic_message_count,
                    messageCount,
                    messageCount,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textHint,
            )
        }
        if (hasUnreadNow && onMarkReadClick != null) {
            IconButton(onClick = onMarkReadClick) {
                Icon(
                    imageVector = Icons.Outlined.MarkChatRead,
                    contentDescription = stringResource(R.string.chat_topic_mark_read),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                )
            }
        } else if (!hasUnreadNow && onMarkUnread != null) {
            IconButton(onClick = onMarkUnread) {
                Icon(
                    imageVector = Icons.Outlined.MarkChatUnread,
                    contentDescription = stringResource(R.string.chat_topic_mark_unread),
                    tint = palette.textSecondary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                )
            }
        }
        if (canManageTopics) {
            IconButton(onClick = { onEditTopic(topic) }) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = stringResource(R.string.chat_topic_edit),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                )
            }
        }
    }
}

@Composable
internal fun ChatDetailTopicBanners(
    error: ChatTopicValidationError?,
    sendWarning: String?,
    isClosed: Boolean,
    isMuted: Boolean,
    onClearError: () -> Unit,
    onClearSendWarning: () -> Unit,
) {
    val palette = LocalChatPalette.current
    if (error != null) {
        Box(
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.md,
                vertical = MaodouDesign.Spacing.xs,
            ),
        ) {
            ChatTopicErrorBanner(error = error, onDismiss = onClearError)
        }
    }
    if (!sendWarning.isNullOrBlank()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)
                .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs),
        ) {
            Text(
                text = sendWarning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClearSendWarning) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
    if (isClosed) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)
                .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                .background(palette.systemMessageBackground)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
        ) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(MaodouDesign.Size.iconSmall),
            )
            Text(
                text = stringResource(R.string.chat_topic_closed_banner),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
        }
    }
    if (isMuted) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)
                .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.chat_topic_muted_send_banner),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}
