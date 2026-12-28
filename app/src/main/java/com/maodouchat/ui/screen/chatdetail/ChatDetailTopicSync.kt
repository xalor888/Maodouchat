package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.maodouchat.data.repository.ChatTopicNetworkRepository
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicSendEvent
import com.maodouchat.network.api.ChatTopicsSnapshot
import com.maodouchat.network.api.mapChatTopicError
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.ChatTopicPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface ChatTopicSyncGateway {
    suspend fun getTopics(): Result<ChatTopicsSnapshot>
    suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic>
    suspend fun updateTopic(
        topicId: String,
        title: String? = null,
        iconEmoji: String? = null,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
    ): Result<ChatTopic>
    suspend fun deleteTopic(topicId: String): Result<Boolean>
    suspend fun assignMessage(messageId: String, topicId: String?): Result<Long>
    suspend fun updateTopicReadState(
        topicId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
    ): Result<ChatTopicReadState> = Result.failure(UnsupportedOperationException("read state sync unsupported"))
    suspend fun markAllTopicsRead(): Result<List<ChatTopicReadState>> =
        Result.failure(UnsupportedOperationException("mark all read unsupported"))
}

@Composable
internal fun rememberChatDetailTopicState(
    chatId: String,
    context: Context,
    isSyncedGroup: Boolean = false,
    currentUserId: String = "",
    myMemberRole: String? = null,
    isMuted: Boolean = false,
    isContactBlocked: Boolean = false,
    syncStatus: ChatTopicSyncStatus = remember(chatId) { ChatTopicSyncStatus() },
): ChatDetailTopicState {
    val appContext = context.applicationContext
    val coroutineScope = rememberCoroutineScope()
    val repository = remember { ChatTopicNetworkRepository() }
    var syncRequestTick by remember(chatId, isSyncedGroup) { mutableIntStateOf(0) }
    val latestRole = rememberUpdatedState(myMemberRole)
    val latestMuted = rememberUpdatedState(isMuted)
    val latestBlocked = rememberUpdatedState(isContactBlocked)
    val latestUserId = rememberUpdatedState(currentUserId)
    val topicState = remember(chatId, isSyncedGroup) {
        val gateway = if (isSyncedGroup && chatId.isNotBlank()) {
            createChatTopicSyncGateway(chatId, repository)
        } else {
            null
        }
        ChatDetailTopicState(
            persist = { nextData ->
                if (chatId.isNotBlank()) {
                    val ownerId = latestUserId.value
                    coroutineScope.launch(Dispatchers.IO) {
                        if (ownerId.isBlank() || CurrentSession.ownerUserId() == ownerId) {
                            ChatTopicPreferences.save(appContext, chatId, nextData)
                        }
                    }
                }
            },
            isSyncedGroup = isSyncedGroup,
            syncGateway = gateway,
            scope = coroutineScope,
            ownerUserIdProvider = { latestUserId.value.ifBlank { CurrentSession.ownerUserId().orEmpty() } },
            isSessionActive = { expectedUserId ->
                expectedUserId.isNotBlank() && CurrentSession.ownerUserId() == expectedUserId
            },
            myMemberRoleProvider = { latestRole.value },
            isMutedProvider = { latestMuted.value },
            isContactBlockedProvider = { latestBlocked.value },
            onRequestSync = { syncRequestTick += 1 },
        )
    }
    LaunchedEffect(chatId, isSyncedGroup, currentUserId) {
        if (chatId.isBlank()) return@LaunchedEffect
        val expectedVersion = topicState.mutationVersion
        val loaded = withContext(Dispatchers.IO) {
            ChatTopicPreferences.load(appContext, chatId)
        }
        topicState.applyLoadedData(loaded, expectedVersion)
        syncStatus.markLocalLoaded(chatId)
    }
    LaunchedEffect(chatId, isSyncedGroup, currentUserId, myMemberRole, isMuted) {
        if (isSyncedGroup) {
            topicState.invalidateServerPermissions()
        }
    }
    LaunchedEffect(chatId, isSyncedGroup, currentUserId, myMemberRole, isMuted, syncRequestTick, syncStatus.requestedSyncTick) {
        if (!isSyncedGroup || chatId.isBlank() || currentUserId.isBlank()) return@LaunchedEffect
        if (!BackgroundSessionGate.mayContinue(currentUserId)) return@LaunchedEffect
        val expectedVersion = topicState.mutationVersion
        val expectedReadVersions = topicState.snapshotReadVersions()
        topicState.isSyncing = true
        val result = try {
            repository.getTopics(chatId)
        } finally {
            topicState.isSyncing = false
        }
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        result.onSuccess { snapshot ->
            topicState.applySyncedSnapshot(snapshot, expectedVersion, currentUserId, expectedReadVersions)
            syncStatus.markSyncCompleted(chatId, succeeded = true)
        }.onFailure { error ->
            syncStatus.markSyncCompleted(chatId, succeeded = false)
            if (topicState.showTopicsSheet) {
                topicState.actionError = mapChatTopicError(error)
            }
        }
    }
    LaunchedEffect(appContext, chatId, isSyncedGroup, currentUserId) {
        val application = activeSyncedApplication(appContext, chatId, isSyncedGroup, currentUserId) ?: return@LaunchedEffect
        val dispatcher = AppRuntime.realtimeDispatcherOrNull(application) ?: return@LaunchedEffect
        dispatcher.groupTopicReadEvents
            .filter { it.chatId == chatId }
            .collect { event ->
                if (!canContinueSession(currentUserId)) return@collect
                topicState.applySyncedReadState(
                    readState = ChatTopicReadState(
                        topicId = event.topicId,
                        lastReadMessageId = event.lastReadMessageId,
                        lastReadTimestampMs = event.lastReadTimestampMs,
                        markedUnread = event.markedUnread,
                        unreadCount = event.unreadCount,
                        firstUnreadMessageId = event.firstUnreadMessageId,
                        updatedAtMs = event.updatedAtMs,
                    ),
                    expectedUserId = currentUserId,
                )
            }
    }
    LaunchedEffect(appContext, chatId, isSyncedGroup, currentUserId) {
        val application = activeSyncedApplication(appContext, chatId, isSyncedGroup, currentUserId) ?: return@LaunchedEffect
        val dispatcher = AppRuntime.realtimeDispatcherOrNull(application) ?: return@LaunchedEffect
        merge(
            dispatcher.groupTopicsEvents.filter { it.chatId == chatId }.map { Unit },
            dispatcher.groupRevisionEvents.filter { it.chatId == chatId }.map { Unit },
        ).collect {
            if (canContinueSession(currentUserId)) {
                syncRequestTick += 1
            }
        }
    }
    LaunchedEffect(appContext, chatId, isSyncedGroup, currentUserId) {
        val application = activeSyncedApplication(appContext, chatId, isSyncedGroup, currentUserId) ?: return@LaunchedEffect
        val bus = AppRuntime.chatTopicSendEventsOrNull(application) ?: return@LaunchedEffect
        bus.events
            .filter { it.chatId == chatId && it.ownerUserId == currentUserId }
            .collect { event ->
                if (!canContinueSession(currentUserId)) return@collect
                when (event) {
                    is ChatTopicSendEvent.Assigned -> {
                        topicState.applyConfirmedMessageAssignment(
                            messageId = event.messageId,
                            topicId = event.topicId,
                            updatedAtMs = event.updatedAtMs,
                        )
                        syncRequestTick += 1
                    }
                    is ChatTopicSendEvent.Failed -> {
                        topicState.applyTopicSendFailure(
                            statusCode = event.statusCode,
                            serverCode = event.serverCode,
                        )
                        if (event.serverCode in TOPIC_SYNC_ON_FAILURE_CODES) {
                            syncRequestTick += 1
                        }
                    }
                }
            }
    }
    return topicState
}

private fun activeSyncedApplication(
    appContext: Context,
    chatId: String,
    isSyncedGroup: Boolean,
    currentUserId: String,
): Application? {
    if (!isSyncedGroup || chatId.isBlank() || currentUserId.isBlank()) return null
    return appContext as? Application
}

private fun canContinueSession(userId: String): Boolean =
    CurrentSession.ownerUserId() == userId && BackgroundSessionGate.mayContinue(userId)

private fun createChatTopicSyncGateway(
    chatId: String,
    repository: ChatTopicNetworkRepository,
): ChatTopicSyncGateway = object : ChatTopicSyncGateway {
    override suspend fun getTopics(): Result<ChatTopicsSnapshot> =
        repository.getTopics(chatId)

    override suspend fun createTopic(title: String, iconEmoji: String): Result<ChatTopic> =
        repository.createTopic(chatId, title, iconEmoji)

    override suspend fun updateTopic(
        topicId: String,
        title: String?,
        iconEmoji: String?,
        isPinned: Boolean?,
        isClosed: Boolean?,
    ): Result<ChatTopic> = repository.updateTopic(
        chatId = chatId,
        topicId = topicId,
        title = title,
        iconEmoji = iconEmoji,
        isPinned = isPinned,
        isClosed = isClosed,
    )

    override suspend fun deleteTopic(topicId: String): Result<Boolean> =
        repository.deleteTopic(chatId, topicId)

    override suspend fun assignMessage(messageId: String, topicId: String?): Result<Long> =
        repository.assignMessage(chatId, messageId, topicId)

    override suspend fun updateTopicReadState(
        topicId: String,
        lastReadMessageId: String?,
        markedUnread: Boolean,
    ): Result<ChatTopicReadState> = repository.updateTopicReadState(
        chatId = chatId,
        topicId = topicId,
        lastReadMessageId = lastReadMessageId,
        markedUnread = markedUnread,
    )

    override suspend fun markAllTopicsRead(): Result<List<ChatTopicReadState>> =
        repository.markAllTopicsRead(chatId)
}

private val TOPIC_SYNC_ON_FAILURE_CODES = setOf(
    "TOPIC_CLOSED",
    "TOPIC_NOT_FOUND",
    "TOPIC_FORBIDDEN",
    "TOPIC_MUTED",
    "SENDER_MUTED",
    "GROUP_REVISION_MISMATCH",
)
