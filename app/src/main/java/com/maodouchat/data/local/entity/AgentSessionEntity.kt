package com.maodouchat.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import org.json.JSONArray
import org.json.JSONObject

/**
 * AI 会话（退役 `maodou_local_ai-<userId>` 加密 prefs 里的 sessions_json）。
 * 会话头按列存；消息体是变长列表，沿用 AgentSessionCodec 的消息 JSON 形状
 * 存一列（role/content/toolCallId/toolName），与旧 JSON 逐字段一致。
 * sortOrder 存旧 JSON 数组顺序（新会话追加在最后，保留上限 12 条时取最后 12 条）。
 */
@Entity(
    tableName = "agent_sessions",
    primaryKeys = ["ownerUserId", "id"],
    indices = [
        Index(value = ["ownerUserId"]),
    ],
)
data class AgentSessionEntity(
    val ownerUserId: String,
    val id: String,
    val title: String,
    val createdAt: Long,
    val messagesJson: String,
    val sortOrder: Int,
    /** 最近一次消息变化时间；会话列表按它倒序。v43 之前没有该列，迁移时回落 createdAt。 */
    val updatedAt: Long = createdAt,
    /** 用户手动重命名后的标题；自动标题仍写 title，列空时表示没重命名过。 */
    val titleOverride: String = "",
)

fun AgentSession.toEntity(
    ownerUserId: String,
    sortOrder: Int,
    titleOverride: String = "",
    activityAt: Long = updatedAt,
): AgentSessionEntity =
    AgentSessionEntity(
        ownerUserId = ownerUserId,
        id = id,
        title = title,
        createdAt = createdAt,
        messagesJson = encodeAgentMessages(messages),
        sortOrder = sortOrder,
        updatedAt = activityAt,
        titleOverride = titleOverride,
    )

fun AgentSessionEntity.toModel(): AgentSession? = runCatching {
    val sessionJson = JSONObject()
        .put("id", id)
        .put("title", titleOverride.ifBlank { title })
        .put("createdAt", createdAt)
        .put("updatedAt", updatedAt.takeIf { it > 0 } ?: createdAt)
        .put("messages", JSONArray(messagesJson))
    AgentSessionCodec.parseSessions("[$sessionJson]").singleOrNull()
}.getOrNull()

/** 消息数组编码，与 AgentSessionCodec.encodeSessions 里的消息循环逐字段一致。 */
internal fun encodeAgentMessages(messages: List<AgentChatMessage>): String {
    val array = JSONArray()
    messages.filter { it.role != "tool" || it.content.isNotBlank() }.forEach { m ->
        val o = JSONObject()
            .put("role", m.role)
            .put("content", m.content)
            .put("toolCallId", m.toolCallId.orEmpty())
            .put("toolName", m.toolName.orEmpty())
        if (m.toolCalls.isNotEmpty()) {
            val calls = JSONArray()
            m.toolCalls.forEach { call ->
                calls.put(
                    JSONObject()
                        .put("id", call.id)
                        .put("name", call.name)
                        .put("argumentsJson", call.argumentsJson)
                )
            }
            o.put("toolCalls", calls)
        }
        array.put(o)
    }
    return array.toString()
}
