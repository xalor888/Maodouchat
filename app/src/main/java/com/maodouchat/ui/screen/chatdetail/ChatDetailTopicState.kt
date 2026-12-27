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
import com.maodouchat.domain.conversation.ChatTopicMessageMeta
import com.maodouchat.domain.conversation.ChatTopicMutationResult
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicSendEvent
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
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
    suspend fun updateTopicReadState(
        topicId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
    ): Result<ChatTopicReadState> = Result.failure(UnsupportedOperationException("read state sync unsupported"))
    suspend fun markAllTopicsRead(): Result<List<ChatTopicReadState>> =
        Result.failure(UnsupportedOperationException("mark all read unsupported"))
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
    var suppressAutoReadTopicId by mutableStateOf<String?>(null)
        private set
    private val entryUnreadByTopic = LinkedHashMap<String, ChatTopicUnreadInfo>()
    private val readVersionsByTopic = LinkedHashMap<String, Int>()
    private var serverCanManageTopics by mutableStateOf<Boolean?>(null)
    private var serverCanAssignOwnMessages by mutableStateOf<Boolean?>(null)
    var mutationVersion by mutableIntStateOf(0)
        private set

    fun snapshotReadVersions(): Map<String, Int> = readVersionsByTopic.toMap()

    fun entryUnreadFor(topicId: String): ChatTopicUnreadInfo? = entryUnreadByTopic[topicId]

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
        val effectiveTs = updatedAtMs.takeIf { it > 0L } ?: nowMs()
        var nextData = if (cleanMessageId in data.messageTopicIds) {
            data
        } else {
            ChatTopicPolicy.assignMessage(
                data = data,
                messageId = cleanMessageId,
                topicId = cleanTopicId,
                nowMs = effectiveTs,
            )
        }
        val ownerId = ownerUserIdProvider()
        if (ownerId.isNotBlank() && effectiveTs > 0L && cleanMessageId !in nextData.messageMetaById) {
            val nextMeta = LinkedHashMap(nextData.messageMetaById)
            nextMeta[cleanMessageId] = ChatTopicMessageMeta(
                senderUserId = ownerId,
                serverTimestampMs = effectiveTs,
            )
            nextData = nextData.copy(messageMetaById = nextMeta)
        }
        nextData = ChatTopicPolicy.markTopicReadLocal(
            data = nextData,
            topicId = cleanTopicId,
            messageId = cleanMessageId,
            timestampMs = effectiveTs,
            nowMs = effectiveTs,
            isSyncedGroup = isSyncedGroup,
            currentUserId = ownerId,
        )
        nextReadVersion(cleanTopicId)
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
        expectedReadVersions: Map<String, Int> = emptyMap(),
    ) {
        if (!isSessionActive(expectedUserId)) return
        serverCanManageTopics = snapshot.canManageTopics
        serverCanAssignOwnMessages = snapshot.canAssignOwnMessages
        if (mutationVersion != expectedVersion) return
        val normalized = ChatTopicPolicy.normalizeData(snapshot.data)
        val validTopicIds = normalized.topics.mapTo(HashSet()) { it.id }
        val mergedReadStates = LinkedHashMap<String, ChatTopicReadState>()
        for (topicId in validTopicIds) {
            val localState = data.readStates[topicId]
            val remoteState = normalized.readStates[topicId]
            val localVersion = readVersionsByTopic[topicId] ?: 0
            val expectedReadVersion = expectedReadVersions[topicId] ?: 0
            val chosen = if (localVersion != expectedReadVersion && localState != null) {
                localState
            } else {
                ChatTopicPolicy.mergeReadState(localState, remoteState)
            }
            if (chosen != null) {
                mergedReadStates[topicId] = chosen
            }
        }
        val mergedData = normalized.copy(readStates = mergedReadStates)
        data = mergedData
        if (activeTopicId != null && mergedData.topics.none { it.id == activeTopicId }) {
            activeTopicId = null
        }
        entryUnreadByTopic.keys.retainAll(validTopicIds)
        persist(mergedData)
    }

    fun applySyncedReadState(
        readState: ChatTopicReadState,
        expectedUserId: String,
    ) {
        if (!isSessionActive(expectedUserId)) return
        if (data.topics.none { it.id == readState.topicId }) return
        nextReadVersion(readState.topicId)
        val nextData = ChatTopicPolicy.applyReadStateUpdate(data, readState)
        data = nextData
        persist(nextData)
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

    fun openTopic(topicId: String, messages: List<Message> = emptyList()) {
        if (data.topics.any { it.id == topicId }) {
            entryUnreadByTopic[topicId] = ChatTopicPolicy.unreadInfoForTopic(
                data = data,
                topicId = topicId,
                messages = messages,
                currentUserId = ownerUserIdProvider(),
                isSyncedGroup = isSyncedGroup,
            )
            if (suppressAutoReadTopicId == topicId) {
                suppressAutoReadTopicId = null
            }
            showTopicsSheet = false
            actionError = null
            activeTopicId = topicId
        }
    }

    fun closeTopicView() {
        activeTopicId?.let { closedId ->
            entryUnreadByTopic.remove(closedId)
            if (suppressAutoReadTopicId == closedId) {
                suppressAutoReadTopicId = null
            }
        }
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

    fun markTopicRead(
        topicId: String,
        lastReadMessageId: String? = null,
        lastReadTimestampMs: Long = 0L,
        messages: List<Message> = emptyList(),
        clearSuppress: Boolean = false,
    ) {
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || data.topics.none { it.id == cleanTopicId }) return
        if (clearSuppress && suppressAutoReadTopicId == cleanTopicId) {
            suppressAutoReadTopicId = null
        } else if (!clearSuppress && suppressAutoReadTopicId == cleanTopicId) {
            return
        }
        val cleanMessageId = lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() }
        val existing = data.readStates[cleanTopicId]
        val effectiveTs = if (cleanMessageId != null && isSyncedGroup) {
            data.messageMetaById[cleanMessageId]?.serverTimestampMs?.takeIf { it > 0L }
                ?: lastReadTimestampMs.coerceAtLeast(0L)
        } else {
            lastReadTimestampMs.coerceAtLeast(0L)
        }
        if (cleanMessageId != null) {
            val cmp = ChatTopicPolicy.compareWatermark(
                effectiveTs,
                cleanMessageId,
                existing?.lastReadTimestampMs ?: 0L,
                existing?.lastReadMessageId,
            )
            val clearsMarkedUnread = existing?.markedUnread == true && cmp >= 0
            if (cmp <= 0 && !clearsMarkedUnread) return
        } else {
            val currentUnread = ChatTopicPolicy.unreadInfoForTopic(
                data = data,
                topicId = cleanTopicId,
                messages = messages,
                currentUserId = ownerUserIdProvider(),
                isSyncedGroup = isSyncedGroup,
            )
            if (!currentUnread.hasUnread && existing?.markedUnread != true) return
        }
        val resolvedTarget = if (cleanMessageId == null) {
            val latestServer = if (isSyncedGroup) {
                data.messageTopicIds.entries
                    .filter { it.value == cleanTopicId }
                    .mapNotNull { (msgId, _) ->
                        val meta = data.messageMetaById[msgId] ?: return@mapNotNull null
                        if (meta.serverTimestampMs <= 0L) null else msgId to meta.serverTimestampMs
                    }
                    .maxWithOrNull(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
            } else {
                null
            }
            val latestLocal = ChatTopicPolicy.messagesInTopic(data, cleanTopicId, messages).lastOrNull()
            latestServer ?: latestLocal?.let { it.id to it.timestamp }
        } else {
            cleanMessageId to effectiveTs
        }
        val previousReadState = existing
        val readSeq = nextReadVersion(cleanTopicId)
        val nextData = ChatTopicPolicy.markTopicReadLocal(
            data = data,
            topicId = cleanTopicId,
            messageId = if (cleanMessageId == null && isSyncedGroup) null else resolvedTarget?.first,
            timestampMs = resolvedTarget?.second ?: 0L,
            nowMs = nowMs(),
            isSyncedGroup = isSyncedGroup,
            messages = messages,
            currentUserId = ownerUserIdProvider(),
        )
        data = nextData
        persist(nextData)
        if (!isSyncedGroup) return
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        val expectedUserId = ownerUserIdProvider()
        coroutineScope.launch {
            val result = gateway.updateTopicReadState(
                topicId = cleanTopicId,
                lastReadMessageId = cleanMessageId,
                markedUnread = false,
            )
            if (!isSessionActive(expectedUserId)) return@launch
            if (readVersionsByTopic[cleanTopicId] != readSeq) return@launch
            result.onSuccess { serverReadState ->
                val updated = ChatTopicPolicy.replaceReadState(data, serverReadState)
                data = updated
                persist(updated)
            }.onFailure { error ->
                revertReadState(cleanTopicId, previousReadState)
                actionError = mapChatTopicError(error)
            }
        }
    }

    fun markTopicUnread(
        topicId: String,
        messages: List<Message> = emptyList(),
        closeIfActive: Boolean = false,
    ) {
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || data.topics.none { it.id == cleanTopicId }) return
        suppressAutoReadTopicId = cleanTopicId
        if (closeIfActive && activeTopicId == cleanTopicId) {
            entryUnreadByTopic.remove(cleanTopicId)
            activeTopicId = null
        }
        val previousReadState = data.readStates[cleanTopicId]
        val readSeq = nextReadVersion(cleanTopicId)
        val nextData = ChatTopicPolicy.markTopicUnreadLocal(
            data = data,
            topicId = cleanTopicId,
            nowMs = nowMs(),
            messages = messages,
            isSyncedGroup = isSyncedGroup,
        )
        data = nextData
        persist(nextData)
        if (!isSyncedGroup) return
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        val expectedUserId = ownerUserIdProvider()
        coroutineScope.launch {
            val result = gateway.updateTopicReadState(
                topicId = cleanTopicId,
                lastReadMessageId = null,
                markedUnread = true,
            )
            if (!isSessionActive(expectedUserId)) return@launch
            if (readVersionsByTopic[cleanTopicId] != readSeq) return@launch
            result.onSuccess { serverReadState ->
                val updated = ChatTopicPolicy.replaceReadState(data, serverReadState)
                data = updated
                persist(updated)
            }.onFailure { error ->
                revertReadState(cleanTopicId, previousReadState)
                actionError = mapChatTopicError(error)
            }
        }
    }

    fun markAllTopicsRead(messages: List<Message> = emptyList()) {
        if (data.topics.isEmpty()) return
        suppressAutoReadTopicId = null
        val previousReadStates = data.readStates.toMap()
        val expectedSeqByTopic = data.topics.associate { topic ->
            topic.id to nextReadVersion(topic.id)
        }
        val nextData = ChatTopicPolicy.markAllTopicsReadLocal(
            data = data,
            messages = messages,
            currentUserId = ownerUserIdProvider(),
            nowMs = nowMs(),
            isSyncedGroup = isSyncedGroup,
        )
        data = nextData
        persist(nextData)
        if (!isSyncedGroup) return
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        val expectedUserId = ownerUserIdProvider()
        coroutineScope.launch {
            val result = gateway.markAllTopicsRead()
            if (!isSessionActive(expectedUserId)) return@launch
            result.onSuccess { serverStates ->
                var updated = data
                serverStates.forEach { state ->
                    if (readVersionsByTopic[state.topicId] == expectedSeqByTopic[state.topicId]) {
                        updated = ChatTopicPolicy.replaceReadState(updated, state)
                    }
                }
                data = updated
                persist(updated)
            }.onFailure { error ->
                var reverted = data
                expectedSeqByTopic.forEach { (topicId, expectedSeq) ->
                    if (readVersionsByTopic[topicId] == expectedSeq) {
                        val prev = previousReadStates[topicId]
                        val updatedStates = LinkedHashMap(reverted.readStates)
                        if (prev == null) updatedStates.remove(topicId) else updatedStates[topicId] = prev
                        reverted = reverted.copy(readStates = updatedStates)
                    }
                }
                data = reverted
                persist(reverted)
                actionError = mapChatTopicError(error)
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

    private fun nextReadVersion(topicId: String): Int {
        val next = (readVersionsByTopic[topicId] ?: 0) + 1
        readVersionsByTopic[topicId] = next
        return next
    }

    private fun revertReadState(topicId: String, previous: ChatTopicReadState?) {
        val updatedStates = LinkedHashMap(data.readStates)
        if (previous == null) {
            updatedStates.remove(topicId)
        } else {
            updatedStates[topicId] = previous
        }
        val reverted = data.copy(readStates = updatedStates)
        data = reverted
        persist(reverted)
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
        dispatcher.groupTopicReadEvents
            .filter { it.chatId == chatId }
            .collect { event ->
                if (CurrentSession.ownerUserId() == currentUserId &&
                    BackgroundSessionGate.mayContinue(currentUserId)
                ) {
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
