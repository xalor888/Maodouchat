package com.maodouchat.domain.messaging

/**
 * 重放历史时的工具回执清洗。
 *
 * 上游三种协议都要求 tool 结果紧跟一条带 `tool_calls` 的 assistant 消息，并用
 * 同一个 id 对应。毛豆把 UI 历史落库时只存了 tool 回执、没存 assistant 的
 * `tool_calls`（部分回执连 id 都没有），原样重放会得到
 * 「tool message without a preceding tool_calls」400，第二轮提问直接失败。
 *
 * 这里按协议语义把「没有紧邻 assistant 声明」的回执剔掉；同一轮 assistant
 * 声明了多个 call 时，多个回执都保留。assistant 的最终文本已经在历史里，
 * 丢掉回执不会丢掉用户看到的答案。
 */
object AgentMessageHistoryPolicy {

    fun withoutOrphanToolResults(messages: List<AgentChatMessage>): List<AgentChatMessage> {
        if (messages.none { it.role == "tool" }) return messages
        val cleaned = ArrayList<AgentChatMessage>(messages.size)
        var openCallIds: Set<String> = emptySet()
        for (message in messages) {
            when (message.role) {
                "assistant" -> {
                    openCallIds = message.toolCalls.mapTo(mutableSetOf()) { it.id }
                    cleaned += message
                }
                "tool" -> {
                    val id = message.toolCallId
                    if (id != null && id in openCallIds) {
                        cleaned += message
                        openCallIds = openCallIds - id
                    }
                }
                else -> {
                    openCallIds = emptySet()
                    cleaned += message
                }
            }
        }
        return cleaned
    }
}
