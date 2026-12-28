package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatTopicReadStates
import com.maodouchat.server.db.ChatTopics
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatTopicDto
import com.maodouchat.server.model.ChatTopicReadStateDto
import com.maodouchat.server.model.ChatType
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

private const val MESSAGE_META_QUERY_CHUNK = 500

internal data class TopicMessageMeta(
    val messageId: String,
    val senderUserId: String,
    val serverTimestampMs: Long,
)

internal data class StoredTopicReadState(
    val lastReadMessageId: String?,
    val lastReadTimestampMs: Long,
    val markedUnread: Boolean,
    val updatedAtMs: Long,
)

internal sealed interface TopicGroupAccess {
    data class Member(val isManager: Boolean, val isMuted: Boolean) : TopicGroupAccess
    data class Error(val error: ChatTopicError) : TopicGroupAccess
}

/** Only reads immutable transport metadata (never envelopes or ciphertext). */
internal fun findChatMessageMetadataInTx(chatId: String, messageId: String): ResultRow? =
    MessagingV2Messages.select(
        MessagingV2Messages.id,
        MessagingV2Messages.conversationId,
        MessagingV2Messages.senderUserId,
        MessagingV2Messages.recordClass,
        MessagingV2Messages.serverTimestamp,
    )
        .where {
            (MessagingV2Messages.id eq messageId) and
                (MessagingV2Messages.conversationId eq chatId) and
                (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE)
        }
        .limit(1)
        .firstOrNull()

/** Only reads immutable transport metadata in bounded chunks (never envelopes or ciphertext). */
internal fun loadMessageMetadataByIdsInTx(
    chatId: String,
    messageIds: List<String>,
): Map<String, TopicMessageMeta> {
    val uniqueIds = messageIds.distinct()
    if (uniqueIds.isEmpty()) return emptyMap()
    val result = HashMap<String, TopicMessageMeta>(uniqueIds.size)
    uniqueIds.chunked(MESSAGE_META_QUERY_CHUNK).forEach { chunk ->
        MessagingV2Messages.select(
            MessagingV2Messages.id,
            MessagingV2Messages.senderUserId,
            MessagingV2Messages.serverTimestamp,
        )
            .where {
                (MessagingV2Messages.conversationId eq chatId) and
                    (MessagingV2Messages.recordClass eq MessagingV2RecordClass.MESSAGE) and
                    (MessagingV2Messages.id inList chunk)
            }
            .forEach { row ->
                val id = row[MessagingV2Messages.id]
                result[id] = TopicMessageMeta(
                    messageId = id,
                    senderUserId = row[MessagingV2Messages.senderUserId],
                    serverTimestampMs = row[MessagingV2Messages.serverTimestamp],
                )
            }
    }
    return result
}

internal fun resolveTopicGroupAccessInTx(
    chatId: String,
    actorId: String,
    now: Long,
    lockChat: Boolean,
): TopicGroupAccess? {
    val baseQuery = Chats.select(Chats.id, Chats.isGroup, Chats.chatType)
        .where { Chats.id eq chatId }
    val chat = (if (lockChat) baseQuery.forUpdate() else baseQuery.limit(1))
        .firstOrNull()
        ?: return null
    if (!chat[Chats.isGroup] || chat[Chats.chatType] != ChatType.GROUP) {
        return TopicGroupAccess.Error(ChatTopicError.NotGroup)
    }
    val participant = ChatParticipants.select(ChatParticipants.role, ChatParticipants.mutedUntil)
        .where {
            (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq actorId)
        }
        .limit(1)
        .firstOrNull()
        ?: return TopicGroupAccess.Error(ChatTopicError.Forbidden)
    val role = participant[ChatParticipants.role]
    val isManager = role in ADMIN_ROLES
    val isMuted = role != ROLE_OWNER && participant[ChatParticipants.mutedUntil] > now
    return TopicGroupAccess.Member(isManager = isManager, isMuted = isMuted)
}

internal fun topicParticipantIdsInTx(chatId: String): List<String> =
    ChatParticipants.select(ChatParticipants.userId)
        .where { ChatParticipants.chatId eq chatId }
        .map { it[ChatParticipants.userId] }
        .distinct()

internal fun ResultRow.toTopicDto(): ChatTopicDto = ChatTopicDto(
    id = this[ChatTopics.id],
    chatId = this[ChatTopics.chatId],
    title = this[ChatTopics.title],
    iconEmoji = this[ChatTopics.iconEmoji],
    isPinned = this[ChatTopics.isPinned],
    isClosed = this[ChatTopics.isClosed],
    createdBy = this[ChatTopics.createdBy],
    createdAtMs = this[ChatTopics.createdAt],
    updatedAtMs = this[ChatTopics.updatedAt],
)

internal fun ResultRow.toStoredTopicReadState(): StoredTopicReadState = StoredTopicReadState(
    lastReadMessageId = this[ChatTopicReadStates.lastReadMessageId],
    lastReadTimestampMs = this[ChatTopicReadStates.lastReadTimestamp],
    markedUnread = this[ChatTopicReadStates.markedUnread],
    updatedAtMs = this[ChatTopicReadStates.updatedAt],
)

internal fun buildTopicReadStateDto(
    topicId: String,
    actorId: String,
    stored: StoredTopicReadState?,
    topicMessages: List<TopicMessageMeta>,
): ChatTopicReadStateDto {
    val lastReadMessageId = stored?.lastReadMessageId
    val lastReadTimestampMs = stored?.lastReadTimestampMs ?: 0L
    val unreadIncoming = topicMessages
        .filter { meta ->
            meta.senderUserId != actorId &&
                ChatTopicRepository.isMessageAfterWatermark(
                    timestampMs = meta.serverTimestampMs,
                    messageId = meta.messageId,
                    lastReadTimestampMs = lastReadTimestampMs,
                    lastReadMessageId = lastReadMessageId,
                )
        }
        .sortedWith(compareBy<TopicMessageMeta> { it.serverTimestampMs }.thenBy { it.messageId })
    return ChatTopicReadStateDto(
        topicId = topicId,
        lastReadMessageId = lastReadMessageId,
        lastReadTimestampMs = lastReadTimestampMs,
        markedUnread = stored?.markedUnread == true,
        unreadCount = unreadIncoming.size,
        firstUnreadMessageId = unreadIncoming.firstOrNull()?.messageId,
        updatedAtMs = stored?.updatedAtMs ?: 0L,
    )
}

internal fun latestTopicMessageMeta(messages: List<TopicMessageMeta>): TopicMessageMeta? =
    messages.maxWithOrNull(compareBy<TopicMessageMeta> { it.serverTimestampMs }.thenBy { it.messageId })
