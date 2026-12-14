package com.maodouchat.ai.agent

import com.maodouchat.domain.messaging.AgentChatMessage

/**
 * 工具卡片的参数：结果行本身不存参数，从同一 callId 的 assistant 行取。
 * 找不到时返回空串，卡片只展示工具名与结果。
 */
internal fun agentArgumentsFor(messages: List<AgentChatMessage>, toolCallId: String?): String {
    if (toolCallId.isNullOrBlank()) return ""
    return messages.lastOrNull { row ->
        row.role == "assistant" && row.toolCalls.any { it.id == toolCallId }
    }?.toolCalls?.firstOrNull { it.id == toolCallId }?.argumentsJson.orEmpty()
}
