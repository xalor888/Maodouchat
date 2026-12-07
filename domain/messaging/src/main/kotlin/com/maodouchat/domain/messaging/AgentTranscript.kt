package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall

/**
 * 会话记录的唯一写入口径。
 *
 * 之前服务层只落 `tool` 结果行，assistant 的 `tool_calls` 从来没落过盘：
 * 只要一次工具调用后用户再说一句，历史里就是孤立 tool 行，三协议都会 400。
 * 这里把「assistant(tool_calls) + tool 结果」当成一个整体写入，且按 callId 幂等，
 * 审批暂停/继续、进程重启都不会写出重复或缺失的配对。
 */
object AgentTranscript {

    /** 记录模型要求执行的工具调用（审批前就要落盘，否则拒绝后历史仍是孤立的）。 */
    fun toolRequested(
        messages: MutableList<AgentChatMessage>,
        call: AgentToolCall,
        assistantContent: String = ""
    ): Boolean {
        if (call.id.isBlank()) return false
        if (hasAssistantCall(messages, call.id)) return false
        messages += AgentChatMessage(
            role = "assistant",
            content = assistantContent,
            toolCalls = listOf(call)
        )
        return true
    }

    /** 写入工具结果；缺少 assistant 行时补一条，同一 callId 的结果行只保留一条。 */
    fun toolFinished(
        messages: MutableList<AgentChatMessage>,
        name: String,
        result: String,
        callId: String,
        argumentsJson: String = ""
    ): Boolean {
        if (callId.isBlank()) {
            messages += AgentChatMessage(role = "tool", content = result, toolName = name)
            return true
        }
        toolRequested(
            messages,
            AgentToolCall(id = callId, name = name, argumentsJson = argumentsJson)
        )
        val toolRow = AgentChatMessage(
            role = "tool",
            content = result,
            toolCallId = callId,
            toolName = name
        )
        val existing = messages.indexOfFirst { it.role == "tool" && it.toolCallId == callId }
        if (existing >= 0) {
            messages[existing] = toolRow
            return true
        }
        val anchor = messages.indexOfLast { row ->
            row.role == "assistant" && row.toolCalls.any { it.id == callId }
        }
        var insertAt = anchor + 1
        while (insertAt < messages.size && messages[insertAt].role == "tool") insertAt++
        messages.add(insertAt, toolRow)
        return true
    }

    /** 用户拒绝：同样写一条结果行，保持配对完整，模型下一轮能看到「被拒绝」。 */
    fun toolRejected(
        messages: MutableList<AgentChatMessage>,
        call: AgentToolCall,
        text: String
    ) {
        toolFinished(messages, call.name, text, call.id, call.argumentsJson)
    }

    private fun hasAssistantCall(messages: List<AgentChatMessage>, callId: String): Boolean =
        messages.any { row ->
            row.role == "assistant" && row.toolCalls.any { it.id == callId }
        }
}
