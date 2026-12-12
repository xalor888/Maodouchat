package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentToolCall

data class PendingAgentApproval(
    val call: AgentToolCall,
    val preview: String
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
        val callId: String = "",
        val argumentsJson: String = ""
    ) : AgentTurnEvent
    data class NeedsApproval(val pending: PendingAgentApproval) : AgentTurnEvent
    data class Failed(val message: String) : AgentTurnEvent
}
