package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMessageMeta
import com.maodouchat.domain.conversation.ChatTopicMutationResult
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.ChatTopicsSnapshot
import com.maodouchat.network.api.mapChatTopicError
import com.maodouchat.network.api.mapChatTopicErrorCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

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

    private val readCoordinator = ChatTopicReadCoordinator(
        isSyncedGroup = isSyncedGroup,
        nowMs = nowMs,
        ownerUserIdProvider = ownerUserIdProvider,
        isSessionActive = isSessionActive,
        syncGateway = syncGateway,
        scope = scope,
        getData = { data },
        setData = { data = it },
        persist = persist,
        onError = { actionError = it },
        onCloseActiveTopic = { topicId ->
            if (activeTopicId == topicId) {
                activeTopicId = null
            }
        },
    )

    val suppressAutoReadTopicId: String?
        get() = readCoordinator.suppressAutoReadTopicId

    fun snapshotReadVersions(): Map<String, Int> = readCoordinator.snapshotReadVersions()

    fun entryUnreadFor(topicId: String): ChatTopicUnreadInfo? = readCoordinator.entryUnreadFor(topicId)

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

    private val effectiveMemberRole: String
        get() = if (canManageTopics) "OWNER" else "MEMBER"

    private val canAssignOwnMessages: Boolean
        get() = serverCanAssignOwnMessages ?: !isMutedProvider()

    fun canAssignMessage(message: Message): Boolean =
        ChatTopicPolicy.canAssignMessage(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = effectiveMemberRole,
            currentUserId = ownerUserIdProvider(),
            messageSenderId = message.senderId,
            isMuted = !canAssignOwnMessages,
        )

    fun canUnassignMessage(message: Message, topic: ChatTopic): Boolean =
        ChatTopicPolicy.canUnassignMessage(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = effectiveMemberRole,
            currentUserId = ownerUserIdProvider(),
            messageSenderId = message.senderId,
            isMuted = !canAssignOwnMessages,
            topicIsClosed = topic.isClosed,
        )

    fun canSelectTopic(topic: ChatTopic): Boolean =
        ChatTopicPolicy.canSelectTopic(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = effectiveMemberRole,
            topicIsClosed = topic.isClosed,
        )

    fun canSendInTopic(topic: ChatTopic): Boolean =
        ChatTopicPolicy.canSendInTopic(
            isSyncedGroup = isSyncedGroup,
            myMemberRole = effectiveMemberRole,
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
        readCoordinator.nextReadVersion(cleanTopicId)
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
        clearActiveTopicIfMissing(data.topics)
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
        val mergedReadStates = readCoordinator.mergeSnapshotReadStates(
            localReadStates = data.readStates,
            remoteReadStates = normalized.readStates,
            validTopicIds = validTopicIds,
            expectedReadVersions = expectedReadVersions,
        )
        val mergedData = normalized.copy(readStates = mergedReadStates)
        data = mergedData
        clearActiveTopicIfMissing(mergedData.topics)
        readCoordinator.retainValidTopics(validTopicIds)
        persist(mergedData)
    }

    fun applySyncedReadState(
        readState: ChatTopicReadState,
        expectedUserId: String,
    ) {
        readCoordinator.applySyncedReadState(readState, expectedUserId)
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
        if (data.topics.none { it.id == topicId }) return
        readCoordinator.onTopicOpened(topicId, messages)
        showTopicsSheet = false
        actionError = null
        activeTopicId = topicId
    }

    fun closeTopicView() {
        activeTopicId?.let(readCoordinator::onTopicClosed)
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
        if (!requireManageTopics()) return
        editorTarget = null
        pendingAssignMessageId = assignMessageId
        editorError = null
        actionError = null
        showEditorDialog = true
    }

    fun openEditTopic(topic: ChatTopic) {
        if (!requireManageTopics()) return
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

    fun saveTopic(title: String, iconEmoji: String): ChatTopicMutationResult =
        executeSaveTopic(title, iconEmoji)

    fun togglePinned(topicId: String) = executeTogglePinned(topicId)

    fun toggleClosed(topicId: String) = executeToggleClosed(topicId)

    fun deleteTopic(topicId: String) = executeDeleteTopic(topicId)

    fun assignMessage(messageId: String, topicId: String?) = executeAssignMessage(messageId, topicId)

    fun markTopicRead(
        topicId: String,
        lastReadMessageId: String? = null,
        lastReadTimestampMs: Long = 0L,
        messages: List<Message> = emptyList(),
        clearSuppress: Boolean = false,
    ) = readCoordinator.markTopicRead(topicId, lastReadMessageId, lastReadTimestampMs, messages, clearSuppress)

    fun markTopicUnread(
        topicId: String,
        messages: List<Message> = emptyList(),
        closeIfActive: Boolean = false,
    ) = readCoordinator.markTopicUnread(topicId, messages, closeIfActive)

    fun markAllTopicsRead(messages: List<Message> = emptyList()) {
        readCoordinator.markAllTopicsRead(messages)
    }

    internal fun currentTimeMs(): Long = nowMs()

    internal fun nextTopicId(): String = idGenerator()

    internal fun isSessionStillActive(expectedUserId: String): Boolean = isSessionActive(expectedUserId)

    internal fun requireManageTopics(forEditor: Boolean = false): Boolean {
        if (canManageTopics) return true
        if (forEditor) {
            editorError = ChatTopicValidationError.FORBIDDEN
        } else {
            actionError = ChatTopicValidationError.FORBIDDEN
        }
        return false
    }

    internal fun <T> launchSyncedMutation(
        clearEditorError: Boolean = false,
        onFailure: (Throwable) -> Unit = { error -> actionError = mapChatTopicError(error) },
        request: suspend (ChatTopicSyncGateway) -> Result<T>,
        onSuccess: suspend (T, ChatTopicSyncGateway, String) -> Unit,
    ) {
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        if (isMutating) return
        val expectedUserId = ownerUserIdProvider()
        isMutating = true
        if (clearEditorError) {
            editorError = null
        }
        actionError = null
        coroutineScope.launch {
            try {
                val result = request(gateway)
                if (!isSessionActive(expectedUserId)) return@launch
                result.onSuccess { value ->
                    onSuccess(value, gateway, expectedUserId)
                }.onFailure(onFailure)
            } finally {
                isMutating = false
            }
        }
    }

    internal fun clearActiveTopicIfMatches(topicId: String) {
        readCoordinator.removeEntryUnread(topicId)
        if (activeTopicId == topicId) {
            activeTopicId = null
        }
    }

    internal fun commit(nextData: ChatTopicStoreData) {
        mutationVersion++
        data = nextData
        persist(nextData)
    }

    private fun clearActiveTopicIfMissing(topics: List<ChatTopic>) {
        if (activeTopicId != null && topics.none { it.id == activeTopicId }) {
            activeTopicId = null
        }
    }
}
