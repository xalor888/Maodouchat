package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType

internal object ChatTopicReadStatePolicy {
    fun compareWatermark(
        timestampA: Long,
        messageIdA: String?,
        timestampB: Long,
        messageIdB: String?,
    ): Int {
        val tsCompare = timestampA.compareTo(timestampB)
        if (tsCompare != 0) return tsCompare
        return messageIdA.orEmpty().compareTo(messageIdB.orEmpty())
    }

    fun isMessageAfterWatermark(
        timestampMs: Long,
        messageId: String,
        lastReadTimestampMs: Long,
        lastReadMessageId: String?,
    ): Boolean {
        if (lastReadTimestampMs <= 0L && lastReadMessageId.isNullOrBlank()) return true
        return compareWatermark(timestampMs, messageId, lastReadTimestampMs, lastReadMessageId) > 0
    }

    fun mergeReadState(
        local: ChatTopicReadState?,
        remote: ChatTopicReadState?,
    ): ChatTopicReadState? {
        if (local == null) return remote
        if (remote == null) return local
        val watermarkCompare = compareWatermark(
            remote.lastReadTimestampMs,
            remote.lastReadMessageId,
            local.lastReadTimestampMs,
            local.lastReadMessageId,
        )
        val bestTimestampMs: Long
        val bestMessageId: String?
        if (watermarkCompare >= 0) {
            bestTimestampMs = remote.lastReadTimestampMs
            bestMessageId = remote.lastReadMessageId
        } else {
            bestTimestampMs = local.lastReadTimestampMs
            bestMessageId = local.lastReadMessageId
        }
        val useRemoteFlags = remote.updatedAtMs >= local.updatedAtMs || watermarkCompare > 0
        val markedUnread = if (useRemoteFlags) {
            if (watermarkCompare > 0 && remote.updatedAtMs < local.updatedAtMs) {
                false
            } else {
                remote.markedUnread
            }
        } else {
            local.markedUnread
        }
        val unreadCount = if (useRemoteFlags) {
            remote.unreadCount ?: local.unreadCount
        } else {
            local.unreadCount
        }
        val firstUnreadMessageId = if (useRemoteFlags) {
            if (unreadCount == 0) null else remote.firstUnreadMessageId ?: local.firstUnreadMessageId
        } else {
            if (unreadCount == 0) null else local.firstUnreadMessageId
        }
        return ChatTopicReadState(
            topicId = remote.topicId.ifBlank { local.topicId },
            lastReadMessageId = bestMessageId,
            lastReadTimestampMs = bestTimestampMs,
            markedUnread = markedUnread,
            unreadCount = unreadCount,
            firstUnreadMessageId = firstUnreadMessageId,
            updatedAtMs = maxOf(local.updatedAtMs, remote.updatedAtMs),
        )
    }

    fun mergeReadStates(
        local: Map<String, ChatTopicReadState>,
        remote: Map<String, ChatTopicReadState>,
        validTopicIds: Set<String>,
    ): Map<String, ChatTopicReadState> {
        val merged = LinkedHashMap<String, ChatTopicReadState>()
        for (topicId in validTopicIds) {
            val state = mergeReadState(local[topicId], remote[topicId]) ?: continue
            merged[topicId] = state
        }
        return merged
    }

    fun applyReadStateUpdate(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTopicId = readState.topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val updated = LinkedHashMap(cleanData.readStates)
        val merged = mergeReadState(updated[cleanTopicId], readState.copy(topicId = cleanTopicId))
        if (merged != null) {
            updated[cleanTopicId] = merged
        }
        return cleanData.copy(readStates = updated)
    }

    fun replaceReadState(
        data: ChatTopicStoreData,
        readState: ChatTopicReadState,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTopicId = readState.topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = readState.copy(topicId = cleanTopicId)
        return cleanData.copy(readStates = updated)
    }

    fun markTopicReadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        messageId: String?,
        timestampMs: Long,
        nowMs: Long,
        isSyncedGroup: Boolean,
        messages: List<Message>,
        currentUserId: String,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val existing = cleanData.readStates[cleanTopicId]
        val cleanMessageId = messageId?.trim()?.takeIf { it.isNotEmpty() }
        val targetTs = when {
            cleanMessageId != null && isSyncedGroup -> {
                cleanData.messageMetaById[cleanMessageId]?.serverTimestampMs?.takeIf { it > 0L }
                    ?: timestampMs.coerceAtLeast(0L)
            }
            else -> timestampMs.coerceAtLeast(0L)
        }
        val cmp = compareWatermark(
            targetTs,
            cleanMessageId,
            existing?.lastReadTimestampMs ?: 0L,
            existing?.lastReadMessageId,
        )
        val nextTs = if (cmp >= 0) targetTs else existing?.lastReadTimestampMs ?: 0L
        val nextMsgId = if (cmp >= 0) cleanMessageId else existing?.lastReadMessageId
        val nextMarkedUnread = if (cmp >= 0 || cleanMessageId == null) false else existing?.markedUnread == true
        val remainingUnread: Pair<Int, String?> = if (cleanMessageId == null) {
            0 to null
        } else {
            computeRemainingUnread(
                data = cleanData,
                topicId = cleanTopicId,
                lastReadTimestampMs = nextTs,
                lastReadMessageId = nextMsgId,
                isSyncedGroup = isSyncedGroup,
                messages = messages,
                currentUserId = currentUserId,
            )
        }
        val nextState = ChatTopicReadState(
            topicId = cleanTopicId,
            lastReadMessageId = nextMsgId,
            lastReadTimestampMs = nextTs,
            markedUnread = nextMarkedUnread,
            unreadCount = remainingUnread.first,
            firstUnreadMessageId = remainingUnread.second,
            updatedAtMs = maxOf(existing?.updatedAtMs ?: 0L, nowMs),
        )
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = nextState
        return cleanData.copy(readStates = updated)
    }

    fun markTopicUnreadLocal(
        data: ChatTopicStoreData,
        topicId: String,
        nowMs: Long,
        messages: List<Message>,
        isSyncedGroup: Boolean,
    ): ChatTopicStoreData {
        val cleanData = ChatTopicNormalization.normalizeData(data)
        val cleanTopicId = topicId.trim()
        if (cleanData.topics.none { it.id == cleanTopicId }) return cleanData
        val existing = cleanData.readStates[cleanTopicId]
        val fallbackWatermark = if (existing == null && messages.isNotEmpty()) {
            val topicMessages = ChatTopicMessageResolution.messagesInTopic(cleanData, cleanTopicId, messages)
            val latest = topicMessages.lastOrNull()
            if (latest != null) {
                val latestTs = if (isSyncedGroup) {
                    cleanData.messageMetaById[latest.id]?.serverTimestampMs?.takeIf { it > 0L }
                        ?: latest.timestamp
                } else {
                    latest.timestamp
                }
                latest.id to latestTs
            } else {
                null to 0L
            }
        } else {
            existing?.lastReadMessageId to (existing?.lastReadTimestampMs ?: 0L)
        }
        val nextState = ChatTopicReadState(
            topicId = cleanTopicId,
            lastReadMessageId = fallbackWatermark.first,
            lastReadTimestampMs = fallbackWatermark.second.coerceAtLeast(0L),
            markedUnread = true,
            unreadCount = existing?.unreadCount ?: 0,
            firstUnreadMessageId = existing?.firstUnreadMessageId,
            updatedAtMs = maxOf(existing?.updatedAtMs ?: 0L, nowMs),
        )
        val updated = LinkedHashMap(cleanData.readStates)
        updated[cleanTopicId] = nextState
        return cleanData.copy(readStates = updated)
    }

    fun markAllTopicsReadLocal(
        data: ChatTopicStoreData,
        messages: List<Message>,
        currentUserId: String,
        nowMs: Long,
        isSyncedGroup: Boolean,
    ): ChatTopicStoreData {
        var current = ChatTopicNormalization.normalizeData(data)
        for (topic in current.topics) {
            val topicMessages = ChatTopicMessageResolution.messagesInTopic(current, topic.id, messages)
                .filter { it.status != MessageStatus.SENDING && it.status != MessageStatus.FAILED }
            val latest = topicMessages.lastOrNull()
            val latestServer = if (isSyncedGroup) {
                current.messageTopicIds.entries
                    .filter { it.value == topic.id }
                    .mapNotNull { (msgId, _) ->
                        val meta = current.messageMetaById[msgId] ?: return@mapNotNull null
                        if (meta.serverTimestampMs <= 0L) null else msgId to meta.serverTimestampMs
                    }
                    .maxWithOrNull(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
            } else {
                null
            }
            val targetMsgId = latestServer?.first ?: latest?.id
            val targetTs = latestServer?.second ?: latest?.timestamp ?: 0L
            current = markTopicReadLocal(
                data = current,
                topicId = topic.id,
                messageId = targetMsgId,
                timestampMs = targetTs,
                nowMs = nowMs,
                isSyncedGroup = isSyncedGroup,
                messages = messages,
                currentUserId = currentUserId,
            )
        }
        return current
    }

    private fun computeRemainingUnread(
        data: ChatTopicStoreData,
        topicId: String,
        lastReadTimestampMs: Long,
        lastReadMessageId: String?,
        isSyncedGroup: Boolean,
        messages: List<Message>,
        currentUserId: String,
    ): Pair<Int, String?> {
        val serverCandidates = if (isSyncedGroup) {
            data.messageTopicIds.entries
                .filter { it.value == topicId }
                .mapNotNull { (msgId, _) ->
                    val meta = data.messageMetaById[msgId] ?: return@mapNotNull null
                    if (meta.serverTimestampMs <= 0L) return@mapNotNull null
                    if (currentUserId.isNotBlank() && meta.senderUserId == currentUserId) return@mapNotNull null
                    if (!isMessageAfterWatermark(meta.serverTimestampMs, msgId, lastReadTimestampMs, lastReadMessageId)) {
                        return@mapNotNull null
                    }
                    msgId to meta.serverTimestampMs
                }
                .sortedWith(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
        } else {
            emptyList()
        }
        val localMessages = if (messages.isNotEmpty()) {
            ChatTopicMessageResolution.messagesInTopic(data, topicId, messages).filter { msg ->
                (currentUserId.isBlank() || msg.senderId != currentUserId) &&
                    msg.type != MessageType.SK_DIST &&
                    msg.status != MessageStatus.SENDING &&
                    msg.status != MessageStatus.FAILED &&
                    isMessageAfterWatermark(
                        timestampMs = if (isSyncedGroup) {
                            data.messageMetaById[msg.id]?.serverTimestampMs?.takeIf { it > 0L } ?: msg.timestamp
                        } else {
                            msg.timestamp
                        },
                        messageId = msg.id,
                        lastReadTimestampMs = lastReadTimestampMs,
                        lastReadMessageId = lastReadMessageId,
                    )
            }
        } else {
            emptyList()
        }
        if (serverCandidates.isNotEmpty() && serverCandidates.size >= localMessages.size) {
            return serverCandidates.size to serverCandidates.first().first
        }
        return localMessages.size to localMessages.firstOrNull()?.id
    }
}
