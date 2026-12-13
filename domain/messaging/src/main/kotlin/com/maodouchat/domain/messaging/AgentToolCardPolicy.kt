package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolHostPolicy

/**
 * 工具调用卡片的纯展示规则：状态、截断、重试可见性。
 *
 * 旧卡片只有一行「工具执行：名字（结果前 80 字）」，失败和成功长得一样，
 * 用户看不出这次调用到底成没成、能不能重试、参数是什么。
 */
object AgentToolCardPolicy {

    enum class Status { SUCCESS, FAILURE, REJECTED }

    const val PREVIEW_CHARS: Int = 160
    const val ARGS_CHARS: Int = 120
    const val EMPTY_RESULT: String = "（无输出）"

    private const val ERROR_PREFIX = "Error:"
    private const val REJECTED_ZH = "用户拒绝了"
    private const val REJECTED_EN = "User rejected"

    fun statusOf(message: AgentChatMessage): Status {
        val text = message.content.trim()
        if (text.startsWith(REJECTED_ZH) || text.startsWith(REJECTED_EN)) return Status.REJECTED
        if (text.startsWith(ERROR_PREFIX)) return Status.FAILURE
        if (text == AgentToolHistoryRepair.MISSING_TOOL_RESULT) return Status.FAILURE
        if (text.equals(AgentToolHostPolicy.NOT_SIGNED_IN, ignoreCase = true)) return Status.FAILURE
        return Status.SUCCESS
    }

    fun showRetry(message: AgentChatMessage): Boolean = statusOf(message) == Status.FAILURE

    fun resultPreview(message: AgentChatMessage): String {
        val single = message.content.replace('\n', ' ').replace('\t', ' ').trim()
        if (single.isBlank()) return EMPTY_RESULT
        if (single.length <= PREVIEW_CHARS) return single
        return single.take(PREVIEW_CHARS - 1).trimEnd() + "…"
    }

    /** 空名返回空串：由 UI 层换成可本地化的「内部指令」。 */
    fun toolLabel(message: AgentChatMessage): String =
        message.toolName?.trim().orEmpty()

    fun argumentsSummary(argumentsJson: String): String {
        val single = argumentsJson.replace('\n', ' ').trim()
        if (single.isBlank()) return ""
        if (single.length <= ARGS_CHARS) return single
        return single.take(ARGS_CHARS - 1).trimEnd() + "…"
    }
}
