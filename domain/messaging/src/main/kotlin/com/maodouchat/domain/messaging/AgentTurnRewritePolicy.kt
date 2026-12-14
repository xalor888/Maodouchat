package com.maodouchat.domain.messaging

/**
 * 重新生成 / 编辑重发时对当前会话消息的裁剪计划。
 *
 * 两者都是「从某条消息起截断，再用同一句（或改后的句子）重新提问」，区别只在起点：
 * 重新生成从目标回复前面那条用户消息起截断，编辑重发从被编辑的用户消息本身起截断。
 * 截断必须一直删到末尾，否则会留下没有对应提问的助手回复或孤儿工具回执。
 */
data class AgentRewritePlan(
    val dropFromIndex: Int,
    val userText: String
)

object AgentTurnRewritePolicy {

    fun regeneratePlan(messages: List<AgentChatMessage>, assistantIndex: Int): AgentRewritePlan? {
        if (assistantIndex !in messages.indices) return null
        if (messages[assistantIndex].role != "assistant") return null
        val userIndex = (assistantIndex - 1 downTo 0).firstOrNull { messages[it].role == "user" } ?: return null
        val userText = messages[userIndex].content.trim()
        if (userText.isEmpty()) return null
        return AgentRewritePlan(dropFromIndex = userIndex, userText = userText)
    }

    fun editPlan(messages: List<AgentChatMessage>, userIndex: Int, newText: String): AgentRewritePlan? {
        if (userIndex !in messages.indices) return null
        if (messages[userIndex].role != "user") return null
        val userText = newText.trim()
        if (userText.isEmpty()) return null
        return AgentRewritePlan(dropFromIndex = userIndex, userText = userText)
    }
}
