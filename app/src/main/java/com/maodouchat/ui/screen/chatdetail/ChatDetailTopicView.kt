package com.maodouchat.ui.screen.chatdetail

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Date

@Composable
internal fun ChatDetailTopicView(
    topic: ChatTopic,
    messages: List<Message>,
    directAssignedMessageIds: Set<String>,
    currentUserId: String,
    resolveSenderName: (Message) -> String?,
    onClose: () -> Unit,
    onEditTopic: (ChatTopic) -> Unit,
    onJumpToMessage: (String) -> Unit,
    onUnassignMessage: (String) -> Unit,
    canManageTopics: Boolean = true,
    canUnassignMessage: (Message) -> Boolean = { it.id in directAssignedMessageIds },
    error: ChatTopicValidationError? = null,
    onClearError: () -> Unit = {},
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val encryptedLabel = stringResource(R.string.message_preview_encrypted)
    val youLabel = stringResource(R.string.chat_message_info_you)
    val mediaLabel: (MessageType) -> String = { type ->
        forwardPreviewText(type)?.let { resources.getString(chatMessagePreviewTextResId(it)) }
            ?: encryptedLabel
    }
    val timeFormatter = remember(context) { DateFormat.getTimeFormat(context) }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.chatBackground)
            .navigationBarsPadding(),
    ) {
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
                        messages.size,
                        messages.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textHint,
                )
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
        if (error != null) {
            Box(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)) {
                ChatTopicErrorBanner(error = error, onDismiss = onClearError)
            }
        }

        if (topic.isClosed) {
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

        if (messages.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.xl),
            ) {
                Text(
                    text = stringResource(R.string.chat_topic_view_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textHint,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.md),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                items(messages, key = { it.id }) { message ->
                    val isDirect = message.id in directAssignedMessageIds
                    val isReply = !message.parsedMeta().replyToId.isNullOrBlank()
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
                    TopicMessageCard(
                        senderName = senderName,
                        timeText = if (message.timestamp > 0L) timeFormatter.format(Date(message.timestamp)) else "",
                        preview = preview,
                        isInheritedReply = isReply && !isDirect,
                        canUnassign = isDirect && canUnassignMessage(message),
                        onClick = { onJumpToMessage(message.id) },
                        onUnassign = { onUnassignMessage(message.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopicMessageCard(
    senderName: String,
    timeText: String,
    preview: String,
    isInheritedReply: Boolean,
    canUnassign: Boolean,
    onClick: () -> Unit,
    onUnassign: () -> Unit,
) {
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .background(palette.chatBubbleReceived)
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
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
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
