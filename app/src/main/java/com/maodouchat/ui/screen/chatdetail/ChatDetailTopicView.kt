package com.maodouchat.ui.screen.chatdetail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.ui.theme.LocalChatPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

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
    focusMessageId: String? = null,
    focusTargetVersion: Int = 0,
    focusMessageStillLoading: Boolean = false,
    onFocusMessageConsumed: ((String) -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val listState = rememberLazyListState()
    var input by rememberSaveable(topic.id) { mutableStateOf("") }
    var previousCount by remember(topic.id) { mutableIntStateOf(messages.size) }
    var didInitialScroll by remember(topic.id) { mutableStateOf(false) }
    var highlightedMessageId by remember(topic.id) { mutableStateOf<String?>(null) }
    val cleanFocusMessageId = focusMessageId?.trim()?.takeIf(String::isNotEmpty)
    val entryFirstUnreadId = entryUnreadInfo?.firstUnreadMessageId
    val entryUnreadCount = entryUnreadInfo?.unreadCount ?: 0
    val isNearBottom by remember(messages.size) {
        derivedStateOf {
            isTopicListNearBottom(
                messageCount = messages.size,
                lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                canScrollForward = listState.canScrollForward,
            )
        }
    }
    val sendHint = stringResource(
        resolveTopicSendHintResId(
            isBlocked = isBlocked,
            isMuted = isMuted,
            canSendInTopic = canSendInTopic,
            isTopicClosed = topic.isClosed,
        ),
    )
    val hasUnreadNow = liveUnreadCount > 0 || isMarkedUnread

    LaunchedEffect(topic.id, messages.size, entryFirstUnreadId, cleanFocusMessageId, focusMessageStillLoading) {
        val focusIndex = cleanFocusMessageId?.let { targetId ->
            messages.indexOfFirst { message -> message.id == targetId }.takeIf { it >= 0 }
        }
        if (cleanFocusMessageId != null && focusIndex == null && focusMessageStillLoading) {
            previousCount = messages.size
            return@LaunchedEffect
        }
        val targetIndex = if (!didInitialScroll) {
            resolveTopicInitialScrollIndex(messages, entryFirstUnreadId, cleanFocusMessageId)
        } else {
            null
        }
        if (targetIndex != null) {
            listState.scrollToItem(targetIndex)
            didInitialScroll = true
        } else if (shouldAutoScrollTopicList(previousCount, messages.size, isNearBottom)) {
            listState.animateScrollToItem(messages.lastIndex)
        }
        previousCount = messages.size
    }

    LaunchedEffect(topic.id, cleanFocusMessageId, focusTargetVersion, messages, focusMessageStillLoading) {
        val targetId = cleanFocusMessageId ?: return@LaunchedEffect
        val focusIndex = messages.indexOfFirst { message -> message.id == targetId }
        if (focusIndex < 0) {
            if (!focusMessageStillLoading) {
                onFocusMessageConsumed?.invoke(targetId)
            }
            return@LaunchedEffect
        }
        listState.scrollToItem(focusIndex)
        didInitialScroll = true
        highlightedMessageId = targetId
        try {
            delay(TOPIC_FOCUS_HIGHLIGHT_MS)
        } finally {
            if (highlightedMessageId == targetId) {
                highlightedMessageId = null
            }
        }
        onFocusMessageConsumed?.invoke(targetId)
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
                val target = resolveTopicAutoReadTarget(messages, lastVisibleIndex, isMarkedUnread)
                if (target != null) {
                    onMarkRead(target.messageId, target.timestampMs, false)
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
        ChatDetailTopicHeader(
            topic = topic,
            messageCount = messages.size,
            hasUnreadNow = hasUnreadNow,
            canManageTopics = canManageTopics,
            onClose = onClose,
            onEditTopic = onEditTopic,
            onMarkReadClick = if (onMarkRead != null) {
                {
                    val latestConfirmed = messages.lastConfirmedTopicMessage()
                    onMarkRead(latestConfirmed?.id, latestConfirmed?.timestamp ?: 0L, true)
                }
            } else {
                null
            },
            onMarkUnread = onMarkUnread,
        )
        ChatDetailTopicBanners(
            error = error,
            sendWarning = sendWarning,
            isClosed = topic.isClosed,
            isMuted = isMuted,
            onClearError = onClearError,
            onClearSendWarning = onClearSendWarning,
        )
        ChatDetailTopicMessageList(
            messages = messages,
            directAssignedMessageIds = directAssignedMessageIds,
            currentUserId = currentUserId,
            listState = listState,
            entryFirstUnreadId = entryFirstUnreadId,
            entryUnreadCount = entryUnreadCount,
            liveUnreadCount = liveUnreadCount,
            isNearBottom = isNearBottom,
            canSendInTopic = canSendInTopic,
            resolveSenderName = resolveSenderName,
            canUnassignMessage = canUnassignMessage,
            onJumpToMessage = onJumpToMessage,
            onUnassignMessage = onUnassignMessage,
            onRetryMessage = onRetryMessage,
            onMarkRead = onMarkRead,
            highlightedMessageId = highlightedMessageId,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
        if (onSendMessage != null) {
            ChatDetailTopicComposer(
                input = input,
                sendHint = sendHint,
                canSendInTopic = canSendInTopic,
                hasSendWarning = !sendWarning.isNullOrBlank(),
                onInputChange = { nextValue -> input = nextValue },
                onClearSendWarning = onClearSendWarning,
                onSend = { body ->
                    if (onSendMessage(body)) {
                        input = ""
                    }
                }
            )
        }
    }
}

internal const val TOPIC_FOCUS_HIGHLIGHT_MS = 1_800L
