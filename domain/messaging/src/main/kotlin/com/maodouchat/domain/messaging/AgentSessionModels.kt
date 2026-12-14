package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentToolCall

data class PendingAgentApproval(
    val call: AgentToolCall,
    val preview: String,
    /** 进程重建后读回的行：原审批凭证已随进程消失，只能拒绝、不能批准。 */
    val restoredFromDisk: Boolean = false,
)

sealed interface AgentTurnEvent {
    data class TextDelta(val text: String) : AgentTurnEvent
    data class AssistantFinal(val text: String) : AgentTurnEvent
    data class ToolStarted(val name: String) : AgentTurnEvent
    data class ToolFinished(
        val name: String,
        val result: String,
        /** 产生这条结果的工具调用 id；写回 `messages` 时用于对应拒绝回执。 */
        val toolCallId: String? = null,
    ) : AgentTurnEvent
    data class NeedsApproval(val pending: PendingAgentApproval) : AgentTurnEvent
    data class Failed(val message: String) : AgentTurnEvent
}
