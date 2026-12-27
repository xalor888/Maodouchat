package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicUnreadInfo
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.mapChatTopicError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ChatTopicReadCoordinator(
    private val isSyncedGroup: Boolean,
    private val nowMs: () -> Long,
    private val ownerUserIdProvider: () -> String,
    private val isSessionActive: (String) -> Boolean,
    private val syncGateway: ChatTopicSyncGateway?,
    private val scope: CoroutineScope?,
    private val getData: () -> ChatTopicStoreData,
    private val setData: (ChatTopicStoreData) -> Unit,
    private val persist: (ChatTopicStoreData) -> Unit,
    private val onError: (ChatTopicValidationError) -> Unit,
    private val onCloseActiveTopic: (String) -> Unit,
) {
    var suppressAutoReadTopicId by mutableStateOf<String?>(null)
        private set
    private val entryUnreadByTopic = LinkedHashMap<String, ChatTopicUnreadInfo>()
    private val readVersionsByTopic = LinkedHashMap<String, Int>()

    fun snapshotReadVersions(): Map<String, Int> = readVersionsByTopic.toMap()

    fun entryUnreadFor(topicId: String): ChatTopicUnreadInfo? = entryUnreadByTopic[topicId]

    fun removeEntryUnread(topicId: String) {
        entryUnreadByTopic.remove(topicId)
    }

    fun retainValidTopics(validTopicIds: Set<String>) {
        entryUnreadByTopic.keys.retainAll(validTopicIds)
    }

    fun nextReadVersion(topicId: String): Int {
        val next = (readVersionsByTopic[topicId] ?: 0) + 1
        readVersionsByTopic[topicId] = next
        return next
    }

    fun mergeSnapshotReadStates(
        localReadStates: Map<String, ChatTopicReadState>,
        remoteReadStates: Map<String, ChatTopicReadState>,
        validTopicIds: Set<String>,
        expectedReadVersions: Map<String, Int>,
    ): Map<String, ChatTopicReadState> {
        val merged = LinkedHashMap<String, ChatTopicReadState>()
        for (topicId in validTopicIds) {
            val localState = localReadStates[topicId]
            val remoteState = remoteReadStates[topicId]
            val localVersion = readVersionsByTopic[topicId] ?: 0
            val expectedVersion = expectedReadVersions[topicId] ?: 0
            val chosen = if (localVersion != expectedVersion && localState != null) {
                localState
            } else {
                ChatTopicPolicy.mergeReadState(localState, remoteState)
            }
            if (chosen != null) {
                merged[topicId] = chosen
            }
        }
        return merged
    }

    fun onTopicOpened(topicId: String, messages: List<Message>) {
        entryUnreadByTopic[topicId] = ChatTopicPolicy.unreadInfoForTopic(
            data = getData(),
            topicId = topicId,
            messages = messages,
            currentUserId = ownerUserIdProvider(),
            isSyncedGroup = isSyncedGroup,
        )
        if (suppressAutoReadTopicId == topicId) {
            suppressAutoReadTopicId = null
        }
    }

    fun onTopicClosed(topicId: String) {
        entryUnreadByTopic.remove(topicId)
        if (suppressAutoReadTopicId == topicId) {
            suppressAutoReadTopicId = null
        }
    }

    fun applySyncedReadState(
        readState: ChatTopicReadState,
        expectedUserId: String,
    ) {
        if (!isSessionActive(expectedUserId)) return
        val current = getData()
        if (current.topics.none { it.id == readState.topicId }) return
        nextReadVersion(readState.topicId)
        applyAndPersist(ChatTopicPolicy.applyReadStateUpdate(current, readState))
    }

    fun markTopicRead(
        topicId: String,
        lastReadMessageId: String? = null,
        lastReadTimestampMs: Long = 0L,
        messages: List<Message> = emptyList(),
        clearSuppress: Boolean = false,
    ) {
        val current = getData()
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || current.topics.none { it.id == cleanTopicId }) return
        if (suppressAutoReadTopicId == cleanTopicId) {
            if (clearSuppress) {
                suppressAutoReadTopicId = null
            } else {
                return
            }
        }
        val cleanMessageId = lastReadMessageId?.trim()?.takeIf { it.isNotEmpty() }
        val existing = current.readStates[cleanTopicId]
        val effectiveTs = if (cleanMessageId != null && isSyncedGroup) {
            current.messageMetaById[cleanMessageId]?.serverTimestampMs?.takeIf { it > 0L }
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
                data = current,
                topicId = cleanTopicId,
                messages = messages,
                currentUserId = ownerUserIdProvider(),
                isSyncedGroup = isSyncedGroup,
            )
            if (!currentUnread.hasUnread && existing?.markedUnread != true) return
        }
        val resolvedTarget = if (cleanMessageId == null) {
            resolveLatestReadTarget(current, cleanTopicId, messages)
        } else {
            cleanMessageId to effectiveTs
        }
        val readSeq = nextReadVersion(cleanTopicId)
        val nextData = ChatTopicPolicy.markTopicReadLocal(
            data = current,
            topicId = cleanTopicId,
            messageId = if (cleanMessageId == null && isSyncedGroup) null else resolvedTarget?.first,
            timestampMs = resolvedTarget?.second ?: 0L,
            nowMs = nowMs(),
            isSyncedGroup = isSyncedGroup,
            messages = messages,
            currentUserId = ownerUserIdProvider(),
        )
        applyAndPersist(nextData)
        launchSingleReadStateSync(
            topicId = cleanTopicId,
            readSeq = readSeq,
            previousReadState = existing,
        ) { gateway ->
            gateway.updateTopicReadState(
                topicId = cleanTopicId,
                lastReadMessageId = cleanMessageId,
                markedUnread = false,
            )
        }
    }

    fun markTopicUnread(
        topicId: String,
        messages: List<Message> = emptyList(),
        closeIfActive: Boolean = false,
    ) {
        val current = getData()
        val cleanTopicId = topicId.trim()
        if (cleanTopicId.isEmpty() || current.topics.none { it.id == cleanTopicId }) return
        suppressAutoReadTopicId = cleanTopicId
        if (closeIfActive) {
            entryUnreadByTopic.remove(cleanTopicId)
            onCloseActiveTopic(cleanTopicId)
        }
        val previousReadState = current.readStates[cleanTopicId]
        val readSeq = nextReadVersion(cleanTopicId)
        val nextData = ChatTopicPolicy.markTopicUnreadLocal(
            data = current,
            topicId = cleanTopicId,
            nowMs = nowMs(),
            messages = messages,
            isSyncedGroup = isSyncedGroup,
        )
        applyAndPersist(nextData)
        launchSingleReadStateSync(
            topicId = cleanTopicId,
            readSeq = readSeq,
            previousReadState = previousReadState,
        ) { gateway ->
            gateway.updateTopicReadState(
                topicId = cleanTopicId,
                lastReadMessageId = null,
                markedUnread = true,
            )
        }
    }

    fun markAllTopicsRead(messages: List<Message> = emptyList()) {
        val current = getData()
        if (current.topics.isEmpty()) return
        suppressAutoReadTopicId = null
        val previousReadStates = current.readStates.toMap()
        val expectedSeqByTopic = current.topics.associate { topic ->
            topic.id to nextReadVersion(topic.id)
        }
        val nextData = ChatTopicPolicy.markAllTopicsReadLocal(
            data = current,
            messages = messages,
            currentUserId = ownerUserIdProvider(),
            nowMs = nowMs(),
            isSyncedGroup = isSyncedGroup,
        )
        applyAndPersist(nextData)
        if (!isSyncedGroup) return
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        val expectedUserId = ownerUserIdProvider()
        coroutineScope.launch {
            val result = gateway.markAllTopicsRead()
            if (!isSessionActive(expectedUserId)) return@launch
            result.onSuccess { serverStates ->
                var updated = getData()
                serverStates.forEach { state ->
                    if (readVersionsByTopic[state.topicId] == expectedSeqByTopic[state.topicId]) {
                        updated = ChatTopicPolicy.replaceReadState(updated, state)
                    }
                }
                applyAndPersist(updated)
            }.onFailure { error ->
                revertReadStates(previousReadStates, expectedSeqByTopic)
                onError(mapChatTopicError(error))
            }
        }
    }

    private fun resolveLatestReadTarget(
        current: ChatTopicStoreData,
        topicId: String,
        messages: List<Message>,
    ): Pair<String, Long>? {
        val latestServer = if (isSyncedGroup) {
            current.messageTopicIds.entries
                .filter { it.value == topicId }
                .mapNotNull { (msgId, _) ->
                    val meta = current.messageMetaById[msgId] ?: return@mapNotNull null
                    if (meta.serverTimestampMs <= 0L) null else msgId to meta.serverTimestampMs
                }
                .maxWithOrNull(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
        } else {
            null
        }
        val latestLocal = ChatTopicPolicy.messagesInTopic(current, topicId, messages).lastOrNull()
        return latestServer ?: latestLocal?.let { it.id to it.timestamp }
    }

    private fun launchSingleReadStateSync(
        topicId: String,
        readSeq: Int,
        previousReadState: ChatTopicReadState?,
        request: suspend (ChatTopicSyncGateway) -> Result<ChatTopicReadState>,
    ) {
        if (!isSyncedGroup) return
        val gateway = syncGateway ?: return
        val coroutineScope = scope ?: return
        val expectedUserId = ownerUserIdProvider()
        coroutineScope.launch {
            val result = request(gateway)
            if (!isSessionActive(expectedUserId)) return@launch
            if (readVersionsByTopic[topicId] != readSeq) return@launch
            result.onSuccess { serverReadState ->
                applyAndPersist(ChatTopicPolicy.replaceReadState(getData(), serverReadState))
            }.onFailure { error ->
                val previousStates = if (previousReadState == null) {
                    emptyMap()
                } else {
                    mapOf(topicId to previousReadState)
                }
                revertReadStates(previousStates, mapOf(topicId to readSeq))
                onError(mapChatTopicError(error))
            }
        }
    }

    private fun revertReadStates(
        previousReadStates: Map<String, ChatTopicReadState>,
        expectedSeqByTopic: Map<String, Int>,
    ) {
        var reverted = getData()
        val updatedStates = LinkedHashMap(reverted.readStates)
        expectedSeqByTopic.forEach { (topicId, expectedSeq) ->
            if (readVersionsByTopic[topicId] == expectedSeq) {
                val previous = previousReadStates[topicId]
                if (previous == null) {
                    updatedStates.remove(topicId)
                } else {
                    updatedStates[topicId] = previous
                }
            }
        }
        reverted = reverted.copy(readStates = updatedStates)
        applyAndPersist(reverted)
    }

    private fun applyAndPersist(nextData: ChatTopicStoreData) {
        setData(nextData)
        persist(nextData)
    }
}
