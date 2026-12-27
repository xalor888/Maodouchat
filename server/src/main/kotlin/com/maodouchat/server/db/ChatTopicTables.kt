package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/** 群聊话题元数据表；仅存话题标题/图标/状态元数据，不存储消息正文或预览。 */
object ChatTopics : Table("chat_topics") {
    val id = varchar("id", 64)
    val chatId = varchar("chat_id", 50)
    val title = varchar("title", 64)
    val titleNormalized = varchar("title_normalized", 64)
    val iconEmoji = varchar("icon_emoji", 32).default("💬")
    val isPinned = bool("is_pinned").default(false)
    val isClosed = bool("is_closed").default(false)
    val createdBy = varchar("created_by", 50)
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id, name = "pk_chat_topics")

    init {
        uniqueIndex("uidx_chat_topics_chat_title", chatId, titleNormalized)
        index("idx_chat_topics_chat_sort", false, chatId, isPinned, updatedAt, id)
    }
}

/** 消息与话题的归属元数据表；仅记录 message_id -> topic_id，不存储任何消息明文。 */
object ChatTopicMessages : Table("chat_topic_messages") {
    val chatId = varchar("chat_id", 50)
    val messageId = varchar("message_id", 100)
    val topicId = varchar("topic_id", 64)
    val assignedBy = varchar("assigned_by", 50)
    val assignedAt = long("assigned_at")
    override val primaryKey = PrimaryKey(chatId, messageId, name = "pk_chat_topic_messages")

    init {
        index("idx_chat_topic_messages_topic", false, chatId, topicId, assignedAt, messageId)
        index("idx_chat_topic_messages_message", false, messageId)
    }
}

/** 成员维度的话题已读水位与手动未读标记表；仅存消息 ID/时间戳游标，不存储正文或信封。 */
object ChatTopicReadStates : Table("chat_topic_read_states") {
    val chatId = varchar("chat_id", 50)
    val topicId = varchar("topic_id", 64)
    val userId = varchar("user_id", 50)
    val lastReadMessageId = varchar("last_read_message_id", 100).nullable()
    val lastReadTimestamp = long("last_read_timestamp").default(0L)
    val markedUnread = bool("marked_unread").default(false)
    val updatedAt = long("updated_at").default(0L)
    override val primaryKey = PrimaryKey(chatId, topicId, userId, name = "pk_chat_topic_read_states")

    init {
        index("idx_chat_topic_read_states_user_chat", false, userId, chatId)
        index("idx_chat_topic_read_states_chat_topic", false, chatId, topicId)
    }
}
