package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage

// 轮次引擎的工具结果文案，自 app 侧 AgentSessionEngine 收敛；
// 未知工具文案与宿主侧同一句，复用 AgentToolHostPolicy，不另存副本。
object AgentTurnMessagePolicy {

    const val TOOL_DENIED: String = "Error: tool denied"

    const val APPROVAL_REQUIRED: String = "该操作未获用户批准，已停止执行"

    const val TOO_MANY_ROUNDS: String = "工具轮次过多，已停止"

    const val PRIVILEGED_HALLUCINATION_NOTE: String =
        "助手不能执行未审批的特权动作，请以本机实际结果为准。"

    fun unknownTool(name: String): String = AgentToolHostPolicy.unknownTool(name)

    // 轮次开始前丢掉历史末尾与刚发用户消息重复的那几条，避免同一句进两遍。
    fun dropDuplicateLastUser(history: List<AgentChatMessage>, lastUserText: String): List<AgentChatMessage> =
        history.dropLastWhile { it.role == "user" && it.content == lastUserText }

    /**
     * 只保留成对的 assistant(tool_calls) / tool 消息。
     *
     * 停止生成或进程被杀后，历史里可能只剩一条已经落库的 tool 回执；OpenAI 兼容协议
     * 要求 `role=tool` 紧跟同 id 的 assistant tool_calls，孤立回执会让下一轮请求直接 400。
     */
    fun sanitizeHistory(history: List<AgentChatMessage>): List<AgentChatMessage> {
        val out = mutableListOf<AgentChatMessage>()
        var i = 0
        while (i < history.size) {
            val message = history[i]
            if (message.role == "assistant" && message.toolCalls.isNotEmpty()) {
                var j = i + 1
                val results = mutableListOf<AgentChatMessage>()
                while (j < history.size && history[j].role == "tool") {
                    results += history[j]
                    j++
                }
                val answered = results.mapNotNull { it.toolCallId }.toSet()
                if (message.toolCalls.all { it.id in answered }) {
                    out += message
                    out += results
                }
                i = j
                continue
            }
            if (message.role == "tool") {
                i++
                continue
            }
            out += message
            i++
        }
        return out
    }
}
