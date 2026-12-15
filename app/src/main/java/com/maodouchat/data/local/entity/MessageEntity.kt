package com.maodouchat.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MessageReactionJsonPolicy

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["chatId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("chatId"),
        Index("timestamp"),
        Index("type"),
        Index(value = ["chatId", "type", "timestamp"]),
        // B7: 仅追加索引，与 MIGRATION_27_28 保持一致，保证新建库与迁移库 schema 等价
        Index(value = ["chatId", "timestamp"]),
        // Retained for schema compatibility with historical v28 databases; v2 outbox uses its own table.
        Index(value = ["status", "senderId", "timestamp"]),
        Index("expiresAt"),
        Index(value = ["type", "timestamp"]),
        // 回复话题串：GROUP BY replyToId 统计回复数、按 replyToId 拉取整串的索引。
        Index(value = ["chatId", "replyToId"])
    ]
)
data class MessageEntity(
    @PrimaryKey
    val id: String,
    val chatId: String,
    val senderId: String,
    val content: String,
    val type: String = MessageType.TEXT.name,
    val timestamp: Long = System.currentTimeMillis(),
    val status: String = MessageStatus.SENT.name,
    val editedAt: Long? = null,
    val starred: Boolean = false,
    val reactionsJson: String = "[]",
    val expiresAt: Long? = null,
    // 8.49 修复：sealed-sender 标志持久化——此前仅存于瞬态域字段，DB round-trip 后恒为
    // false，断线重连从 outbox 重发的密封消息会以非密封方式发送（隐私降级）
    val sealedSender: Boolean = false,
    // v42：V2 消息正文不再携带 <meta>，元数据（回复引用/提及/转发来源等）必须单独持久化。
    // 旧行为空时回退解析正文里的 <meta>，保持对历史消息的向后兼容。
    val metaJson: String = "",
    // v50：回复话题串——被回复消息的 id。metaJson 里已存 replyToId，此处冗余出列只为
    // GROUP BY 统计回复数与按 replyToId 拉串走索引，避免解析 JSON。null = 非回复。
    @ColumnInfo(defaultValue = "NULL")
    val replyToId: String? = null
)

fun MessageEntity.toDomain(): Message {
    val domain = Message(
        id = id,
        chatId = chatId,
        senderId = senderId,
        content = content,
        type = MessageType.fromWire(type),
        timestamp = timestamp,
        status = MessageStatus.fromWire(status),
        editedAt = editedAt,
        starred = starred,
        reactions = MessageReactionJsonPolicy.decodeReactions(reactionsJson),
        expiresAt = expiresAt?.takeIf { it > 0L },
        sealedSender = sealedSender
    )
    val meta = if (metaJson.isBlank()) {
        domain.parsedMeta()
    } else {
        runCatching { MessageMetaJson.fromJsonString(metaJson) }.getOrDefault(domain.parsedMeta())
    }
    return domain.copy(meta = meta)
}

fun Message.toEntity(): MessageEntity = MessageEntity(
    id = id,
    chatId = chatId,
    senderId = senderId,
    content = content,
    type = type.name,
    timestamp = timestamp,
    status = status.name,
    editedAt = editedAt,
    starred = starred,
    reactionsJson = MessageReactionJsonPolicy.encodeReactions(reactions),
    expiresAt = expiresAt?.takeIf { it > 0L },
    sealedSender = sealedSender,
    metaJson = if (meta == MessageMeta()) "" else MessageMetaJson.encodeMessageMeta(meta),
    replyToId = meta.replyToId
)
