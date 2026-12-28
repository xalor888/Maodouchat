package com.maodouchat.server.repository

import java.util.Locale
import java.util.UUID

/**
 * 群聊话题仓储门面：按查询、生命周期、归属/发送锁、已读水位拆至同目录簇文件，
 * 保留既有构造签名、API、错误语义、事务边界与锁序不变。
 */
class ChatTopicRepository(
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val idGenerator: () -> String = { "topic_${UUID.randomUUID().toString().replace("-", "")}" },
) {

    suspend fun listTopics(chatId: String, actorId: String): ChatTopicListResult =
        listTopicsImpl(chatId, actorId)

    suspend fun createTopic(
        chatId: String,
        actorId: String,
        title: String,
        iconEmoji: String = DEFAULT_ICON_EMOJI,
    ): ChatTopicMutateResult = createTopicImpl(chatId, actorId, title, iconEmoji)

    suspend fun updateTopic(
        chatId: String,
        topicId: String,
        actorId: String,
        title: String? = null,
        iconEmoji: String? = null,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
    ): ChatTopicMutateResult = updateTopicImpl(chatId, topicId, actorId, title, iconEmoji, isPinned, isClosed)

    suspend fun deleteTopic(
        chatId: String,
        topicId: String,
        actorId: String,
    ): ChatTopicDeleteResult = deleteTopicImpl(chatId, topicId, actorId)

    suspend fun assignMessage(
        chatId: String,
        messageId: String,
        topicId: String?,
        actorId: String,
    ): ChatTopicAssignResult = assignMessageImpl(chatId, messageId, topicId, actorId)

    suspend fun updateTopicReadState(
        chatId: String,
        topicId: String,
        actorId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
    ): ChatTopicReadStateResult = updateTopicReadStateImpl(chatId, topicId, actorId, lastReadMessageId, markedUnread)

    suspend fun markAllTopicsRead(
        chatId: String,
        actorId: String,
    ): ChatTopicReadAllResult = markAllTopicsReadImpl(chatId, actorId)

    /**
     * 在 V2 发送事务内单调推进发送者本人在目标话题上的已读水位，避免其他设备误计未读。
     * 不读取正文或信封。
     */
    internal fun advanceReadStateForOwnMessageInTx(
        chatId: String,
        topicId: String,
        senderUserId: String,
        messageId: String,
        serverTimestampMs: Long,
    ) = advanceReadStateForOwnMessageInTxImpl(chatId, topicId, senderUserId, messageId, serverTimestampMs)

    /**
     * V2 发送事务内的只读归属查询；调用方必须已在当前线程开启事务。
     * 不读取正文或信封，只返回公开组织元数据。
     */
    internal fun findAssignedTopicIdInTx(chatId: String, messageId: String): String? =
        findAssignedTopicIdInTxImpl(chatId, messageId)

    /**
     * 在调用方事务内锁定目标话题，供消息准入与话题发送共用同一锁序。
     */
    internal fun lockTopicForSendInTx(chatId: String, topicId: String): LockedTopicForSend? =
        lockTopicForSendInTxImpl(chatId, topicId)

    /** 在当前事务内判断群话题归属是否仍有容量。 */
    internal fun hasTopicAssignmentCapacityInTx(chatId: String): Boolean =
        hasTopicAssignmentCapacityInTxImpl(chatId)

    /**
     * 在调用方事务内为刚写入的消息建立话题归属并刷新话题排序时间。
     * 返回写入后的 updatedAt。
     */
    internal fun assignNewMessageToTopicInTx(
        chatId: String,
        topicId: String,
        messageId: String,
        assignedBy: String,
        assignedAt: Long,
        previousTopicUpdatedAt: Long,
    ): Long = assignNewMessageToTopicInTxImpl(
        chatId = chatId,
        topicId = topicId,
        messageId = messageId,
        assignedBy = assignedBy,
        assignedAt = assignedAt,
        previousTopicUpdatedAt = previousTopicUpdatedAt,
    )

    internal data class LockedTopicForSend(
        val id: String,
        val isClosed: Boolean,
        val updatedAt: Long,
    )

    companion object {
        const val DEFAULT_ICON_EMOJI = "💬"
        const val MAX_TITLE_LENGTH = 32
        const val MAX_ICON_LENGTH = 16
        const val MAX_TOPICS_PER_CHAT = 50
        const val MAX_ASSIGNMENTS_PER_CHAT = 2000
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun normalizeTitle(raw: String): String =
            raw.replace(WHITESPACE_REGEX, " ").trim()

        fun normalizeTitleKey(cleanTitle: String): String =
            cleanTitle.lowercase(Locale.ROOT)

        fun normalizeIcon(raw: String): String =
            raw.trim().take(MAX_ICON_LENGTH).ifEmpty { DEFAULT_ICON_EMOJI }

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
    }
}
