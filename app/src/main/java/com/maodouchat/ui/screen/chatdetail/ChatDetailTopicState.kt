package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.maodouchat.core.model.Message
import com.maodouchat.data.repository.ChatTopicNetworkRepository
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMutationResult
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicSendEvent
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.ChatTopicsSnapshot
import com.maodouchat.network.api.mapChatTopicError
import com.maodouchat.network.api.mapChatTopicErrorCode
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.ChatTopicPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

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
}

internal class ChatDetailTopicState(
    private val persist: (ChatTopicStoreData) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    val isSyncedGroup: Boolean = false,
    private val syncGateway: ChatTopicSyncGateway? = null,
    private val scope: CoroutineScope? = null,
    private val ownerUserIdProvider: () -> String = { "" },
    private val isSessionActive: (String) -> Boolean = { true },
    private val myMemberRoleProvider: () -> String? = { null },
    private val isMutedProvider: () -> Boolean = { false },
    private val isContactBlockedProvider: () -> Boolean = { false },
    private val onRequestSync: () -> Unit = {},
) {
    var data by mutableStateOf(ChatTopicStoreData())
    var activeTopicId by mutableStateOf<String?>(null)
    var showTopicsSheet by mutableStateOf(false)
    var messageForTopicPicker by mutableStateOf<Message?>(null)
    var showEditorDialog by mutableStateOf(false)
    var editorTarget by mutableStateOf<ChatTopic?>(null)
    var pendingAssignMessageId by mutableStateOf<String?>(null)
    var editorError by mutableStateOf<ChatTopicValidationError?>(null)
    var actionError by mutableStateOf<ChatTopicValidationError?>(null)
    var sendWarning by mutableStateOf<String?>(null)
    var isSyncing by mutableStateOf(false)
    var isMutating by mutableStateOf(false)
    private var serverCanManageTopics by mutableStateOf<Boolean?>(null)
    private var serverCanAssignOwnMessages by mutableStateOf<Boolean?>(null)
    var mutationVersion by mutableIntStateOf(0)
        private set

    val activeTopic: ChatTopic?
        get() = activeTopicId?.let { id -> data.topics.firstOrNull { it.id == id } }

    val canManageTopics: Boolean
        get() = if (!isSyncedGroup) {
            true
        } else {
            serverCanManageTopics ?: ChatTopicPolicy.canManageTopics(true, myMemberRoleProvider())
        }

    val isEffectivelyMuted: Boolean
        get() = isSyncedGroup && (isMutedProvider() || (!canManageTopics && serverCanAssignOwnMessages == false))

    fun canAssignMessage(message: Message): Boolean {
        if (!isSyncedGroup) return true
        if (canManageTopics) return true
        val allowOwn = serverCanAssignOwnMessages ?: !isMutedProvider()
        val ownerId = ownerUserIdProvider()
        return allowOwn && ownerId.isNotBlank() && message.senderId == ownerId
    }

    fun canUnassignMessage(message: Message, topic: ChatTopic): Boolean {
        if (!isSyncedGroup) return true
        if (canManageTopics) return true
        val allowOwn = serverCanAssignOwnMessages ?: !isMutedProvider()
        val ownerId = ownerUserIdProvider()
        return allowOwn && !topic.isClosed && ownerId.isNotBlank() && message.senderId == ownerId
    }

    fun canSelectTopic(topic: ChatTopic): Boolean =
        ChatTopicPolicy.canSelectTopic(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = if (canManageTopics) "OWNER" else "MEMBER",
            topicIsClosed = topic.isClosed,
        )

    fun canSendInTopic(topic: ChatTopic): Boolean =
        ChatTopicPolicy.canSendInTopic(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = if (canManageTopics) "OWNER" else "MEMBER",
            topicIsClosed = topic.isClosed,
            isMuted = isEffectivelyMuted,
            isContactBlocked = isContactBlockedProvider(),
        )

    fun blockedSendError(topic: ChatTopic): ChatTopicValidationError = when {
        isContactBlockedProvider() -> ChatTopicValidationError.FORBIDDEN
        isEffectivelyMuted -> ChatTopicValidationError.MUTED
        topic.isClosed -> ChatTopicValidationError.TOPIC_CLOSED
        else -> ChatTopicValidationError.FORBIDDEN
    }

    fun clearActionError() {
        actionError = null
    }

    fun clearSendWarning() {
        sendWarning = null
    }

    fun applyConfirmedMessageAssignment(
        messageId: String,
        topicId: String,
        updatedAtMs: Long,
    ) {
        val cleanMessageId = messageId.trim()
        val cleanTopicId = topicId.trim()
        if (cleanMessageId.isEmpty() || cleanTopicId.isEmpty()) return
        if (data.topics.none { it.id == cleanTopicId }) return
        if (cleanMessageId in data.messageTopicIds) return
        val nextData = ChatTopicPolicy.assignMessage(
            data = data,
            messageId = cleanMessageId,
            topicId = cleanTopicId,
            nowMs = updatedAtMs.takeIf { it > 0L } ?: nowMs(),
        )
        commit(nextData)
    }

    fun applyTopicSendFailure(statusCode: Int?, serverCode: String?) {
        actionError = mapChatTopicErrorCode(statusCode, serverCode)
    }

    fun invalidateServerPermissions() {
        serverCanManageTopics = null
        serverCanAssignOwnMessages = null
    }

    fun applyLoadedData(loaded: ChatTopicStoreData, expectedVersion: Int) {
        if (mutationVersion != expectedVersion) return
        data = ChatTopicPolicy.normalizeData(loaded)
        if (activeTopicId != null && data.topics.none { it.id == activeTopicId }) {
            activeTopicId = null
        }
    }

    fun applySyncedSnapshot(
        snapshot: ChatTopicsSnapshot,
        expectedVersion: Int,
        expectedUserId: String,
    ) {
        if (!isSessionActive(expectedUserId)) return
        serverCanManageTopics = snapshot.canManageTopics
        serverCanAssignOwnMessages = snapshot.canAssignOwnMessages
        if (mutationVersion != expectedVersion) return
        val normalized = ChatTopicPolicy.normalizeData(snapshot.data)
        data = normalized
        if (activeTopicId != null && normalized.topics.none { it.id == activeTopicId }) {
            activeTopicId = null
        }
        persist(normalized)
    }

    fun openTopicsSheet() {
        actionError = null
        showTopicsSheet = true
        if (isSyncedGroup) {
            onRequestSync()
        }
    }

    fun dismissTopicsSheet() {
        showTopicsSheet = false
        actionError = null
    }

    fun openTopic(topicId: String) {
        if (data.topics.any { it.id == topicId }) {
            showTopicsSheet = false
            actionError = null
            activeTopicId = topicId
        }
    }

    fun closeTopicView() {
        activeTopicId = null
        actionError = null
        sendWarning = null
    }

    fun openTopicPicker(message: Message) {
        if (!canAssignMessage(message)) return
        actionError = null
        messageForTopicPicker = message
    }

    fun dismissTopicPicker() {
        messageForTopicPicker = null
        actionError = null
    }

    fun openCreateTopic(assignMessageId: String? = null) {
        if (!canManageTopics) {
            actionError = ChatTopicValidationError.FORBIDDEN
            return
        }
        editorTarget = null
        pendingAssignMessageId = assignMessageId
        editorError = null
        actionError = null
        showEditorDialog = true
    }

    fun openEditTopic(topic: ChatTopic) {
        if (!canManageTopics) {
            actionError = ChatTopicValidationError.FORBIDDEN
            return
        }
        editorTarget = topic
        pendingAssignMessageId = null
        editorError = null
        actionError = null
        showEditorDialog = true
    }

    fun dismissEditor() {
        showEditorDialog = false
        editorTarget = null
        pendingAssignMessageId = null
        editorError = null
    }

    fun saveTopic(title: String, iconEmoji: String): ChatTopicMutationResult {
        val target = editorTarget
        val now = nowMs()
        val localValidation = if (target == null) {
            ChatTopicPolicy.createTopic(
                data = data,
                title = title,
                iconEmoji = iconEmoji,
                nowMs = now,
                idGenerator = idGenerator,
            )
        } else {
            ChatTopicPolicy.updateTopic(
                data = data,
                topicId = target.id,
                title = title,
                iconEmoji = iconEmoji,
                nowMs = now,
            )
        }
        if (!localValidation.isSuccess) {
            editorError = localValidation.error
            return localValidation
        }
        if (isSyncedGroup) {
            if (!canManageTopics) {
                editorError = ChatTopicValidationError.FORBIDDEN
                return ChatTopicMutationResult(data, error = ChatTopicValidationError.FORBIDDEN)
            }
            val gateway = syncGateway ?: return localValidation
            val coroutineScope = scope ?: return localValidation
            if (isMutating) return localValidation
            val expectedUserId = ownerUserIdProvider()
            val assignId = pendingAssignMessageId
            val cleanTitle = localValidation.topic?.title.orEmpty()
            val cleanIcon = localValidation.topic?.iconEmoji ?: ChatTopicPolicy.DEFAULT_ICON_EMOJI
            isMutating = true
            editorError = null
            actionError = null
            coroutineScope.launch {
                try {
                    val apiResult = if (target == null) {
                        gateway.createTopic(cleanTitle, cleanIcon)
                    } else {
                        gateway.updateTopic(
                            topicId = target.id,
                            title = cleanTitle,
                            iconEmoji = cleanIcon,
                        )
                    }
                    if (!isSessionActive(expectedUserId)) return@launch
                    apiResult.onSuccess { savedTopic ->
                        var nextData = mergeTopic(data, savedTopic)
                        if (target == null && !assignId.isNullOrBlank()) {
                            gateway.assignMessage(assignId, savedTopic.id).fold(
                                onSuccess = { updatedAtMs ->
                                    if (!isSessionActive(expectedUserId)) return@launch
                                    nextData = ChatTopicPolicy.assignMessage(
                                        data = nextData,
                                        messageId = assignId,
                                        topicId = savedTopic.id,
                                        nowMs = updatedAtMs.takeIf { it > 0L } ?: nowMs(),
                                    )
                                },
                                onFailure = { error ->
                                    if (isSessionActive(expectedUserId)) {
                                        actionError = mapChatTopicError(error)
                                    }
                                },
                            )
                        }
                        commit(nextData)
                        dismissEditor()
                    }.onFailure { error ->
                        editorError = mapChatTopicError(error)
                    }
                } finally {
                    isMutating = false
                }
            }
            return localValidation
        }
        var nextData = localValidation.data
        val assignId = pendingAssignMessageId
        val createdTopicId = localValidation.topic?.id
        if (target == null && !assignId.isNullOrBlank() && !createdTopicId.isNullOrBlank()) {
            nextData = ChatTopicPolicy.assignMessage(
                data = nextData,
                messageId = assignId,
                topicId = createdTopicId,
                nowMs = now,
            )
        }
        commit(nextData)
        dismissEditor()
        return localValidation.copy(data = nextData)
    }

    fun togglePinned(topicId: String) {
        if (isSyncedGroup) {
            if (!canManageTopics) {
                actionError = ChatTopicValidationError.FORBIDDEN
                return
            }
            val existing = data.topics.firstOrNull { it.id == topicId } ?: return
            launchSyncedTopicUpdate(topicId = topicId, isPinned = !existing.isPinned)
            return
        }
        val result = ChatTopicPolicy.togglePinned(data, topicId, nowMs())
        if (result.isSuccess) {
            commit(result.data)
        }
    }

    fun toggleClosed(topicId: String) {
        if (isSyncedGroup) {
            if (!canManageTopics) {
                actionError = ChatTopicValidationError.FORBIDDEN
                return
            }
            val existing = data.topics.firstOrNull { it.id == topicId } ?: return
            launchSyncedTopicUpdate(topicId = topicId, isClosed = !existing.isClosed)
            return
        }
        val result = ChatTopicPolicy.toggleClosed(data, topicId, nowMs())
        if (result.isSuccess) {
            commit(result.data)
        }
    }

    fun deleteTopic(topicId: String) {
        if (isSyncedGroup) {
            if (!canManageTopics) {
                actionError = ChatTopicValidationError.FORBIDDEN
                return
            }
            val gateway = syncGateway ?: return
            val coroutineScope = scope ?: return
            if (isMutating) return
            val expectedUserId = ownerUserIdProvider()
            isMutating = true
            actionError = null
            coroutineScope.launch {
                try {
                    val result = gateway.deleteTopic(topicId)
                    if (!isSessionActive(expectedUserId)) return@launch
                    result.onSuccess {
                        val nextData = ChatTopicPolicy.deleteTopic(data, topicId)
                        if (activeTopicId == topicId) {
                            activeTopicId = null
                        }
                        commit(nextData)
                    }.onFailure { error ->
                        actionError = mapChatTopicError(error)
                    }
                } finally {
                    isMutating = false
                }
            }
            return
        }
        val nextData = ChatTopicPolicy.deleteTopic(data, topicId)
        if (activeTopicId == topicId) {
            activeTopicId = null
        }
        commit(nextData)
    }

    fun assignMessage(messageId: String, topicId: String?) {
        if (isSyncedGroup) {
            val gateway = syncGateway ?: return
            val coroutineScope = scope ?: return
            if (isMutating) return
            val expectedUserId = ownerUserIdProvider()
            isMutating = true
            actionError = null
            coroutineScope.launch {
                try {
                    val result = gateway.assignMessage(messageId, topicId)
                    if (!isSessionActive(expectedUserId)) return@launch
                    result.onSuccess { updatedAtMs ->
                        val nextData = ChatTopicPolicy.assignMessage(
                            data = data,
                            messageId = messageId,
                            topicId = topicId,
                            nowMs = updatedAtMs.takeIf { it > 0L } ?: nowMs(),
                        )
                        commit(nextData)
                        messageForTopicPicker = null
                    }.onFailure { error ->
                        actionError = mapChatTopicError(error)
                    }
                } finally {
                    isMutating = false
                }
            }
            return
        }
        val nextData = ChatTopicPolicy.assignMessage(data, messageId, topicId, nowMs())
        commit(nextData)
        messageForTopicPicker = null
    }

    private fun launchSyncedTopicUpdate(
        topicId: String,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
    ) {
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        if (isMutating) return
        val expectedUserId = ownerUserIdProvider()
        isMutating = true
        actionError = null
        coroutineScope.launch {
            try {
                val result = gateway.updateTopic(
                    topicId = topicId,
                    isPinned = isPinned,
                    isClosed = isClosed,
                )
                if (!isSessionActive(expectedUserId)) return@launch
                result.onSuccess { updatedTopic ->
                    commit(mergeTopic(data, updatedTopic))
                }.onFailure { error ->
                    actionError = mapChatTopicError(error)
                }
            } finally {
                isMutating = false
            }
        }
    }

    private fun mergeTopic(current: ChatTopicStoreData, topic: ChatTopic): ChatTopicStoreData {
        val updatedTopics = if (current.topics.any { it.id == topic.id }) {
            current.topics.map { if (it.id == topic.id) topic else it }
        } else {
            current.topics + topic
        }
        return ChatTopicPolicy.normalizeData(current.copy(topics = updatedTopics))
    }

    private fun commit(nextData: ChatTopicStoreData) {
        mutationVersion++
        data = nextData
        persist(nextData)
    }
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
): ChatDetailTopicState {
    val appContext = context.applicationContext
    val coroutineScope = rememberCoroutineScope()
    val repository = remember { ChatTopicNetworkRepository() }
    var syncRequestTick by remember(chatId, isSyncedGroup) { mutableIntStateOf(0) }
    val latestRole = androidx.compose.runtime.rememberUpdatedState(myMemberRole)
    val latestMuted = androidx.compose.runtime.rememberUpdatedState(isMuted)
    val latestBlocked = androidx.compose.runtime.rememberUpdatedState(isContactBlocked)
    val latestUserId = androidx.compose.runtime.rememberUpdatedState(currentUserId)
    val topicState = remember(chatId, isSyncedGroup) {
        val gateway = if (isSyncedGroup && chatId.isNotBlank()) {
            object : ChatTopicSyncGateway {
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
            }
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
    }
    LaunchedEffect(chatId, isSyncedGroup, currentUserId, myMemberRole, isMuted) {
        if (isSyncedGroup) {
            topicState.invalidateServerPermissions()
        }
    }
    LaunchedEffect(chatId, isSyncedGroup, currentUserId, myMemberRole, isMuted, syncRequestTick) {
        if (!isSyncedGroup || chatId.isBlank() || currentUserId.isBlank()) return@LaunchedEffect
        if (!BackgroundSessionGate.mayContinue(currentUserId)) return@LaunchedEffect
        val expectedVersion = topicState.mutationVersion
        topicState.isSyncing = true
        val result = try {
            repository.getTopics(chatId)
        } finally {
            topicState.isSyncing = false
        }
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        result.onSuccess { snapshot ->
            topicState.applySyncedSnapshot(snapshot, expectedVersion, currentUserId)
        }.onFailure { error ->
            if (topicState.showTopicsSheet) {
                topicState.actionError = mapChatTopicError(error)
            }
        }
    }
    LaunchedEffect(appContext, chatId, isSyncedGroup, currentUserId) {
        if (!isSyncedGroup || chatId.isBlank() || currentUserId.isBlank()) return@LaunchedEffect
        val application = appContext as? android.app.Application ?: return@LaunchedEffect
        val dispatcher = AppRuntime.realtimeDispatcherOrNull(application) ?: return@LaunchedEffect
        merge(
            dispatcher.groupTopicsEvents
                .filter { it.chatId == chatId }
                .map { Unit },
            dispatcher.groupRevisionEvents
                .filter { it.chatId == chatId }
                .map { Unit },
        ).collect {
            if (CurrentSession.ownerUserId() == currentUserId &&
                BackgroundSessionGate.mayContinue(currentUserId)
            ) {
                syncRequestTick += 1
            }
        }
    }
    LaunchedEffect(appContext, chatId, isSyncedGroup, currentUserId) {
        if (!isSyncedGroup || chatId.isBlank() || currentUserId.isBlank()) return@LaunchedEffect
        val application = appContext as? android.app.Application ?: return@LaunchedEffect
        val bus = AppRuntime.chatTopicSendEventsOrNull(application) ?: return@LaunchedEffect
        bus.events
            .filter { it.chatId == chatId && it.ownerUserId == currentUserId }
            .collect { event ->
                if (CurrentSession.ownerUserId() != currentUserId ||
                    !BackgroundSessionGate.mayContinue(currentUserId)
                ) {
                    return@collect
                }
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

private val TOPIC_SYNC_ON_FAILURE_CODES = setOf(
    "TOPIC_CLOSED",
    "TOPIC_NOT_FOUND",
    "TOPIC_FORBIDDEN",
    "TOPIC_MUTED",
    "SENDER_MUTED",
    "GROUP_REVISION_MISMATCH",
)
