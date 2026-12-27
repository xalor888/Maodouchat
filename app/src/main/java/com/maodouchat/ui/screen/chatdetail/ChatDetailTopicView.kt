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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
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
    canSendInTopic: Boolean = true,
    isMuted: Boolean = false,
    isBlocked: Boolean = false,
    sendWarning: String? = null,
    onClearSendWarning: () -> Unit = {},
    onSendMessage: ((String) -> Boolean)? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    entryUnreadInfo: ChatTopicUnreadInfo? = null,
    liveUnreadCount: Int = 0,
    isMarkedUnread: Boolean = false,
    suppressAutoRead: Boolean = false,
    onMarkRead: ((messageId: String?, timestampMs: Long, clearSuppress: Boolean) -> Unit)? = null,
    onMarkUnread: (() -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scrollScope = rememberCoroutineScope()
    val encryptedLabel = stringResource(R.string.message_preview_encrypted)
    val youLabel = stringResource(R.string.chat_message_info_you)
    val mediaLabel: (MessageType) -> String = { type ->
        forwardPreviewText(type)?.let { resources.getString(chatMessagePreviewTextResId(it)) }
            ?: encryptedLabel
    }
    val timeFormatter = remember(context) { DateFormat.getTimeFormat(context) }
    val listState = rememberLazyListState()
    var input by rememberSaveable(topic.id) { mutableStateOf("") }
    var previousCount by remember(topic.id) { mutableIntStateOf(messages.size) }
    var didInitialScroll by remember(topic.id) { mutableStateOf(false) }
    val entryFirstUnreadId = entryUnreadInfo?.firstUnreadMessageId
    val entryUnreadCount = entryUnreadInfo?.unreadCount ?: 0
    val isNearBottom by remember(messages.size) {
        derivedStateOf {
            if (messages.isEmpty()) return@derivedStateOf true
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= messages.lastIndex || !listState.canScrollForward
        }
    }
    val sendHint = when {
        isBlocked -> stringResource(R.string.chat_topic_send_disabled_blocked)
        isMuted -> stringResource(R.string.chat_topic_send_disabled_muted)
        !canSendInTopic && topic.isClosed -> stringResource(R.string.chat_topic_send_disabled_closed)
        else -> stringResource(R.string.chat_topic_send_hint)
    }
    val hasUnreadNow = liveUnreadCount > 0 || isMarkedUnread

    LaunchedEffect(topic.id, messages.size, entryFirstUnreadId) {
        if (!didInitialScroll && messages.isNotEmpty()) {
            val targetIndex = entryFirstUnreadId?.let { id ->
                messages.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            } ?: messages.lastIndex
            listState.scrollToItem(targetIndex)
            didInitialScroll = true
        } else if (messages.size > previousCount && messages.isNotEmpty() && isNearBottom) {
            listState.animateScrollToItem(messages.lastIndex)
        }
        previousCount = messages.size
    }

    LaunchedEffect(topic.id, messages, liveUnreadCount, isMarkedUnread, suppressAutoRead, onMarkRead) {
        if (onMarkRead == null || suppressAutoRead || !hasUnreadNow) return@LaunchedEffect
        if (messages.isEmpty()) {
            if (isMarkedUnread) {
                onMarkRead(null, 0L, false)
            }
            return@LaunchedEffect
        }
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastVisibleIndex ->
                if (lastVisibleIndex < 0) return@collect
                if (lastVisibleIndex < messages.lastIndex) {
                    delay(200L)
                }
                val safeEnd = lastVisibleIndex.coerceAtMost(messages.lastIndex)
                val lastConfirmed = (safeEnd downTo 0)
                    .asSequence()
                    .map { messages[it] }
                    .firstOrNull {
                        it.status != MessageStatus.SENDING && it.status != MessageStatus.FAILED
                    }
                if (lastConfirmed != null) {
                    onMarkRead(lastConfirmed.id, lastConfirmed.timestamp, false)
                } else if (isMarkedUnread && safeEnd == messages.lastIndex) {
                    onMarkRead(null, 0L, false)
                }
            }
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.chatBackground)
            .imePadding()
            .then(if (onSendMessage == null) Modifier.navigationBarsPadding() else Modifier),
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
            if (hasUnreadNow && onMarkRead != null) {
                IconButton(
                    onClick = {
                        val latestConfirmed = messages.lastOrNull {
                            it.status != MessageStatus.SENDING && it.status != MessageStatus.FAILED
                        }
                        onMarkRead(latestConfirmed?.id, latestConfirmed?.timestamp ?: 0L, true)
                    },
                ) {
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
        if (error != null) {
            Box(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)) {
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
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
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
                    Surface(
                        onClick = {
                            scrollScope.launch {
                                listState.animateScrollToItem(messages.lastIndex)
                                val latestConfirmed = messages.lastOrNull {
                                    it.status != MessageStatus.SENDING && it.status != MessageStatus.FAILED
                                }
                                onMarkRead?.invoke(latestConfirmed?.id, latestConfirmed?.timestamp ?: 0L, true)
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = MaodouDesign.Elevation.floating,
                        shadowElevation = MaodouDesign.Elevation.floating,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = MaodouDesign.Spacing.md, bottom = MaodouDesign.Spacing.md)
                            .semantics {
                                contentDescription = resources.getString(R.string.chat_topic_jump_to_latest)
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
            }
        }
        if (onSendMessage != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.pill))
                        .background(palette.chatInputBackground)
                        .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (input.isBlank()) {
                        Text(
                            text = sendHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.chatInputPlaceholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            if (!sendWarning.isNullOrBlank()) {
                                onClearSendWarning()
                            }
                        },
                        enabled = canSendInTopic,
                        singleLine = false,
                        maxLines = 4,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = if (canSendInTopic) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                palette.textHint
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = sendHint },
                    )
                }
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                IconButton(
                    enabled = canSendInTopic && input.isNotBlank(),
                    onClick = {
                        val body = input.trim()
                        if (body.isNotEmpty() && onSendMessage(body)) {
                            input = ""
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = stringResource(R.string.chat_send),
                        tint = if (canSendInTopic && input.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            palette.textHint
                        },
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                    )
                }
            }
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
    canUnassign: Boolean,
    canRetry: Boolean = false,
    onClick: () -> Unit,
    onUnassign: () -> Unit,
    onRetry: () -> Unit = {},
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
