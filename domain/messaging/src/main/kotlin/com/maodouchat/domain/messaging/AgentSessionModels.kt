package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentToolCall

data class PendingAgentApproval(
    val call: AgentToolCall,
    val preview: String
)

sealed interface AgentTurnEvent {
    data class TextDelta(val text: String) : AgentTurnEvent
    data class AssistantFinal(val text: String) : AgentTurnEvent
    data class ToolStarted(val name: String) : AgentTurnEvent
    data class ToolFinished(
        val name: String,
        val result: String,
        /** 产生该结果的 `tool_call id`；回执台账以它为幂等键，旧调用点可省略。 */
        val callId: String = ""
    ) : AgentTurnEvent
    data class NeedsApproval(val pending: PendingAgentApproval) : AgentTurnEvent
    data class Failed(val message: String) : AgentTurnEvent
}
