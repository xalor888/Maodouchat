package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentToolCall

data class PendingAgentApproval(
    val call: AgentToolCall,
    val preview: String,
    /** 进程重建后读回的行：原审批凭证已随进程消失，只能拒绝、不能批准。 */
    val restoredFromDisk: Boolean = false,
    /** 一次性审批凭证：resume 时由引擎核销，直接构造引擎无法伪造。 */
    val token: AgentApprovalToken? = null
)

sealed interface AgentTurnEvent {
    data class TextDelta(val text: String) : AgentTurnEvent
    data class AssistantFinal(val text: String) : AgentTurnEvent
    /**
     * 工具开始执行。`callId` + `argumentsJson` 让服务层能把对应的
     * assistant(tool_calls) 行一起落盘——否则回放时 tool 结果没有归属，上游 400。
     */
    data class ToolStarted(
        val name: String,
        val callId: String = "",
        val argumentsJson: String = ""
    ) : AgentTurnEvent
    data class ToolFinished(
        val name: String,
        val result: String,
        /** 产生这条结果的工具调用 id；写回 `messages` 时用于对应拒绝回执。 */
        val toolCallId: String? = null,
        /** 该调用的参数 JSON：落盘 assistant(tool_calls) 行时一并还原。 */
        val argumentsJson: String = ""
    ) : AgentTurnEvent
    data class NeedsApproval(val pending: PendingAgentApproval) : AgentTurnEvent
    data class Failed(val message: String) : AgentTurnEvent
}
