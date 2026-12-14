package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentToolCall
import org.json.JSONArray
import org.json.JSONObject

// Agent 会话 JSON 编解码与保留上限，自 app 侧 ai/agent 存储簇收敛；
// prefs 读写仍留在 app 侧，只迁编解码与保留规则本身。
object AgentSessionCodec {

    const val MAX_STORED_SESSIONS: Int = 12

    fun retainRecent(sessions: List<AgentSession>): List<AgentSession> =
        sessions.takeLast(MAX_STORED_SESSIONS)

    fun parseSessions(raw: String): List<AgentSession> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isBlank()) continue
                val msgs = o.optJSONArray("messages") ?: JSONArray()
                val messages = buildList {
                    for (j in 0 until msgs.length()) {
                        val m = msgs.optJSONObject(j) ?: continue
                        val calls = m.optJSONArray("toolCalls")
                        val toolCalls = buildList {
                            if (calls != null) {
                                for (k in 0 until calls.length()) {
                                    val c = calls.optJSONObject(k) ?: continue
                                    val id = c.optString("id")
                                    val name = c.optString("name")
                                    if (id.isBlank() || name.isBlank()) continue
                                    add(
                                        AgentToolCall(
                                            id = id,
                                            name = name,
                                            argumentsJson = c.optString("argumentsJson")
                                        )
                                    )
                                }
                            }
                        }
                        add(
                            AgentChatMessage(
                                role = m.optString("role"),
                                content = m.optString("content"),
                                toolCallId = m.optString("toolCallId").takeIf { it.isNotBlank() },
                                toolName = m.optString("toolName").takeIf { it.isNotBlank() },
                                toolCalls = toolCalls
                            )
                        )
                    }
                }
                add(
                    AgentSession(
                        id = id,
                        title = o.optString("title").ifBlank { AgentSessionTitlePolicy.DEFAULT_TITLE },
                        createdAt = o.optLong("createdAt"),
                        messages = messages,
                        updatedAt = o.optLong("updatedAt").takeIf { it > 0 } ?: o.optLong("createdAt")
                    )
                )
            }
        }
    }

    fun encodeSessions(list: List<AgentSession>): String {
        val array = JSONArray()
        list.forEach { s ->
            val msgs = JSONArray()
            s.messages.filter { it.role != "tool" || it.content.isNotBlank() }.forEach { m ->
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
                msgs.put(o)
            }
            array.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("createdAt", s.createdAt)
                    .put("updatedAt", s.updatedAt)
                    .put("messages", msgs)
            )
        }
        return array.toString()
    }
}
