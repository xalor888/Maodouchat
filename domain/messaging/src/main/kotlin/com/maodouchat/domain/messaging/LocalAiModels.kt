package com.maodouchat.domain.messaging

data class AgentChatMessage(
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolCalls: List<AgentToolCall> = emptyList()
)

data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AgentSession(
    val id: String,
    val title: String,
    val createdAt: Long,
    val messages: List<AgentChatMessage>,
    /** 最近一次消息变化的时间；会话列表按它倒序。旧数据没有该字段时回落到 createdAt。 */
    val updatedAt: Long = createdAt
)

enum class AgentOverlayMode {
    DISABLED,
    FOREGROUND_ONLY,
    ALWAYS
}
