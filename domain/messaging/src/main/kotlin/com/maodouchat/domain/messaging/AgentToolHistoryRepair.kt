package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall

/**
 * 把落盘/裁剪后的历史修成三协议都能接受的形状。
 *
 * OpenAI Chat Completions、Anthropic Messages、OpenAI Responses 都要求：
 * - 每条 `tool` 行必须紧跟在一行带同名 `tool_calls` 的 `assistant` 之后；
 * - 每个 `tool_call` 必须有唯一非空 id，且必须有一条对应结果。
 *
 * 旧实现把 assistant 的 `tool_calls` 丢在落盘之外、结果行的 `toolCallId` 也丢了，
 * 加上按条数截断历史，回放时必然出现孤立 tool 行 → 上游 400「tool 结果没有对应的
 * tool_call」。这里在装配前统一修补，保证不会把坏历史发给模型。
 */
object AgentToolHistoryRepair {

    const val MISSING_TOOL_RESULT: String = "Error: tool result missing"

    fun repair(history: List<AgentChatMessage>): List<AgentChatMessage> {
        val out = ArrayList<AgentChatMessage>(history.size)
        // 当前 assistant 行声明的、尚未收到结果的 call，按声明顺序排队。
        var pending: ArrayDeque<AgentToolCall> = ArrayDeque()

        fun flushMissing() {
            while (pending.isNotEmpty()) {
                val call = pending.removeFirst()
                out += AgentChatMessage(
                    role = "tool",
                    content = MISSING_TOOL_RESULT,
                    toolCallId = call.id,
                    toolName = call.name
                )
            }
        }

        history.forEach { message ->
            when (message.role) {
                "tool" -> {
                    val id = message.toolCallId
                    if (id.isNullOrBlank()) return@forEach
                    val index = pending.indexOfFirst { it.id == id }
                    if (index < 0) return@forEach
                    // 只保留排在最前面的那一项结果；中间被跳过的补占位。
                    while (pending.isNotEmpty() && pending.first().id != id) {
                        val missing = pending.removeFirst()
                        out += AgentChatMessage(
                            role = "tool",
                            content = MISSING_TOOL_RESULT,
                            toolCallId = missing.id,
                            toolName = missing.name
                        )
                    }
                    val matched = pending.removeFirst()
                    out += message.copy(
                        toolCallId = matched.id,
                        toolName = message.toolName?.takeIf { it.isNotBlank() } ?: matched.name,
                        content = message.content.ifBlank { MISSING_TOOL_RESULT }
                    )
                }
                "assistant" -> {
                    flushMissing()
                    val calls = message.toolCalls
                        .filter { it.id.isNotBlank() }
                        .distinctBy { it.id }
                    pending = ArrayDeque(calls)
                    out += if (calls.size == message.toolCalls.size) {
                        message
                    } else {
                        message.copy(toolCalls = calls)
                    }
                }
                else -> {
                    flushMissing()
                    out += message
                }
            }
        }
        flushMissing()
        return out
    }
}
