package com.maodouchat.domain.messaging

/**
 * 删除单条 AI 消息时要连带清掉哪些行。
 *
 * 只删一条会留下半轮历史：助手消息被删、同轮工具回执还在，下一问把孤儿
 * tool 行发给模型就是 400。所以：
 * - 删助手消息：连带紧随其后的连续 tool 回执；
 * - 删 tool 回执：连带它所在的整段连续 tool 回执（要么整轮保留，要么整轮删）；
 * - 删用户消息：只删它自己（后续回复保留，历史仍然自洽）。
 *
 * system 行是相邻边界，不会被连带删除。
 */
object AgentMessageDeletePolicy {

    fun removalIndices(messages: List<AgentChatMessage>, targetIndex: Int): List<Int> {
        if (targetIndex !in messages.indices) return emptyList()
        val removed = sortedSetOf(targetIndex)
        when (messages[targetIndex].role) {
            "assistant" -> {
                var index = targetIndex + 1
                while (index < messages.size && messages[index].role == "tool") {
                    removed += index
                    index++
                }
            }
            "tool" -> {
                var index = targetIndex - 1
                while (index >= 0 && messages[index].role == "tool") {
                    removed += index
                    index--
                }
                index = targetIndex + 1
                while (index < messages.size && messages[index].role == "tool") {
                    removed += index
                    index++
                }
            }
        }
        return removed.toList()
    }
}
