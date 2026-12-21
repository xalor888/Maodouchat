package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere

/** Immutable transport metadata. Plaintext and decrypted group state stay on client devices. */
object MessagingV2Messages : Table("messaging_v2_messages") {
    val id = varchar("id", 100)
    val conversationId = varchar("conversation_id", 50) references Chats.id
    /** User id for user/bot traffic, or a reserved service principal such as `system`. */
    val senderUserId = varchar("sender_user_id", 50)
    val senderDeviceId = integer("sender_device_id")
    val kind = varchar("kind", 32)
    /** MESSAGE is user-visible; EVENT/INTERNAL records cannot be starred or pinned. */
    val recordClass = varchar("record_class", 16).default("MESSAGE")
    val groupRevision = long("group_revision").nullable()
    val clientTimestamp = long("client_timestamp")
    val serverTimestamp = long("server_timestamp")
    val requestDigest = varchar("request_digest", 64)
    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_messaging_v2_messages_conversation_time", false, conversationId, serverTimestamp)
        index("idx_messaging_v2_messages_sender_time", false, senderUserId, serverTimestamp)
    }
}

/** Durable mailbox row for one destination device. WebSocket only announces new rows. */
object MessagingV2Envelopes : Table("messaging_v2_envelopes") {
    val id = varchar("id", 100)
    val sequence = long("sequence").autoIncrement().uniqueIndex()
    val messageId = varchar("message_id", 100) references MessagingV2Messages.id
    val recipientUserId = varchar("recipient_user_id", 50) references Users.id
    val recipientDeviceId = integer("recipient_device_id")
    val ciphertextType = varchar("ciphertext_type", 32)
    val ciphertext = text("ciphertext")
    val serverTimestamp = long("server_timestamp")
    val acknowledgedAt = long("acknowledged_at").nullable()
    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(
            "uidx_messaging_v2_envelope_target",
            messageId,
            recipientUserId,
            recipientDeviceId,
        )
        index(
            "idx_messaging_v2_inbox_pending",
            false,
            recipientUserId,
            recipientDeviceId,
            acknowledgedAt,
            sequence,
        )
        index("idx_messaging_v2_envelope_message", false, messageId)
    }
}

/** Per-viewer deduplicated view records for channel messages (P1-5). */
object ChannelMessageViews : Table("channel_message_views") {
    val chatId = varchar("chat_id", 50)
    val messageId = varchar("message_id", 100)
    val viewerId = varchar("viewer_id", 50)
    val viewedAt = long("viewed_at")
    override val primaryKey = PrimaryKey(chatId, messageId, viewerId)

    init {
        index("idx_channel_message_views_chat_message", false, chatId, messageId)
    }
}

internal const val MESSAGING_V2_DELETE_CHUNK_SIZE = 1000

/** 把 `IN (...)` 的参数切成有上限的批次；单个语句的参数数不得超过 PostgreSQL 驱动上限。 */
internal fun <T> List<T>.chunkedForInClause(
    chunkSize: Int = MESSAGING_V2_DELETE_CHUNK_SIZE,
): List<List<T>> {
    require(chunkSize > 0) { "chunkSize must be positive" }
    return chunked(chunkSize)
}

/** Delete a conversation's durable transport rows before deleting the owning chat. */
fun deleteMessagingV2ConversationInTx(
    conversationId: String,
    chunkSize: Int = MESSAGING_V2_DELETE_CHUNK_SIZE,
) {
    require(chunkSize in 1..MESSAGING_V2_DELETE_CHUNK_SIZE) {
        "chunkSize must be in 1..$MESSAGING_V2_DELETE_CHUNK_SIZE"
    }
    // Service rows can exist without transport metadata (for example, after a
    // partially migrated Bot conversation), so they must not depend on messageIds.
    ServiceMessages.deleteWhere { ServiceMessages.chatId eq conversationId }
    ChannelMessageViews.deleteWhere { ChannelMessageViews.chatId eq conversationId }
    val messageIds = MessagingV2Messages.select(MessagingV2Messages.id)
        .where { MessagingV2Messages.conversationId eq conversationId }
        .forUpdate()
        .map { it[MessagingV2Messages.id] }
    if (messageIds.isEmpty()) return
    messageIds.chunkedForInClause(chunkSize).forEach { chunk ->
        StarMessages.deleteWhere { StarMessages.messageId inList chunk }
        PinnedMessages.deleteWhere { PinnedMessages.messageId inList chunk }
        ServiceMessageReactions.deleteWhere { ServiceMessageReactions.messageId inList chunk }
        MessagingV2Envelopes.deleteWhere { MessagingV2Envelopes.messageId inList chunk }
        MessagingV2Messages.deleteWhere { MessagingV2Messages.id inList chunk }
    }
}

/** Remove server-side mailbox and per-user controls when a participant leaves. */
fun deleteMessagingV2ParticipantStateInTx(
    conversationId: String,
    userId: String,
    chunkSize: Int = MESSAGING_V2_DELETE_CHUNK_SIZE,
) {
    require(chunkSize in 1..MESSAGING_V2_DELETE_CHUNK_SIZE) {
        "chunkSize must be in 1..$MESSAGING_V2_DELETE_CHUNK_SIZE"
    }
    val messageIds = MessagingV2Messages.select(MessagingV2Messages.id)
        .where { MessagingV2Messages.conversationId eq conversationId }
        .map { it[MessagingV2Messages.id] }
    if (messageIds.isEmpty()) return
    messageIds.chunkedForInClause(chunkSize).forEach { chunk ->
        StarMessages.deleteWhere {
            (StarMessages.messageId inList chunk) and (StarMessages.userId eq userId)
        }
        ServiceMessageReactions.deleteWhere {
            (ServiceMessageReactions.messageId inList chunk) and
                (ServiceMessageReactions.botUserId eq userId)
        }
        MessagingV2Envelopes.deleteWhere {
            (MessagingV2Envelopes.messageId inList chunk) and
                (MessagingV2Envelopes.recipientUserId eq userId)
        }
    }
}
