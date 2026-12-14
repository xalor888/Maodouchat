package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.LocalAiProvider
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 轮次消息装配：system 提示 + 历史窗口 + 用户文本 + 已审批调用的回填。
object AgentTurnMessages {
    fun base(
        provider: LocalAiProvider,
        history: List<AgentChatMessage>,
        userText: String,
        styleHint: String?
    ): MutableList<AgentChatMessage> {
        val working = systemAndWindow(provider, history, styleHint)
        working += AgentChatMessage(role = "user", content = userText.take(4_000))
        return working
    }

    /**
     * 审批后继续同一轮：历史末尾已经有那条带 `tool_calls` 的 assistant 行，
     * 不能再补一条用户消息，也不能再补一条 assistant 行——否则三协议都会看到
     * 重复的 tool_call id。
     */
    fun resume(
        provider: LocalAiProvider,
        history: List<AgentChatMessage>,
        styleHint: String?
    ): MutableList<AgentChatMessage> = systemAndWindow(provider, history, styleHint)

    private fun systemAndWindow(
        provider: LocalAiProvider,
        history: List<AgentChatMessage>,
        styleHint: String?
    ): MutableList<AgentChatMessage> {
        val now = Instant.now().atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        val working = mutableListOf<AgentChatMessage>()
        working += AgentChatMessage(
            role = "system",
            content = agentSystemPrompt(now, styleHint)
        )
        // 先按条数粗筛（保留原有 historyMessageLimit 语义），再按 token 预算按「轮」裁剪：
        // 长会话里单条工具结果就能撑爆上下文，只按条数截断会直接撞 400。
        val byCount = history.takeLast(provider.clampedHistoryLimit())
            .filter { it.role != "system" }
        val window = AgentSessionHistory
            .trim(byCount, AgentSessionHistory.budgetFor(provider))
            .messages
        // 截断可能正好落在 assistant(tool_calls) 与 tool 结果之间：装配前统一修成
        // 三协议都能接受的形状（补占位结果、丢孤立 tool 行），否则上游直接 400。
        working += AgentToolHistoryRepair.repair(window)
        return working
    }

    suspend fun prefillApprovedCall(
        working: MutableList<AgentChatMessage>,
        approvedCall: AgentToolCall,
        executeTool: suspend (String, String) -> String
    ): AgentTurnEvent.ToolFinished {
        val result = executeTool(approvedCall.name, approvedCall.argumentsJson)
        val toolRow = AgentChatMessage(
            role = "tool",
            content = result,
            toolCallId = approvedCall.id,
            toolName = approvedCall.name
        )
        // 历史里可能已经有这条 assistant 行（审批前已落盘）；此时只替换它的结果行，
        // 不再补一条 assistant，避免出现重复的 tool_call id。
        val assistantIndex = if (approvedCall.id.isBlank()) {
            -1
        } else {
            working.indexOfLast { row ->
                row.role == "assistant" && row.toolCalls.any { it.id == approvedCall.id }
            }
        }
        if (assistantIndex >= 0) {
            val insertAt = replaceOrInsertToolRow(working, assistantIndex, toolRow)
            working.add(insertAt, toolRow)
        } else {
            working += AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(approvedCall)
            )
            working += toolRow
        }
        return AgentTurnEvent.ToolFinished(
            approvedCall.name,
            result,
            approvedCall.id,
            approvedCall.argumentsJson
        )
    }

    /** 结果行应落在该 assistant 行之后、同一批 tool 行末尾；占位结果先删掉。 */
    private fun replaceOrInsertToolRow(
        working: MutableList<AgentChatMessage>,
        assistantIndex: Int,
        toolRow: AgentChatMessage
    ): Int {
        var i = assistantIndex + 1
        while (i < working.size && working[i].role == "tool") {
            if (working[i].toolCallId == toolRow.toolCallId) {
                working.removeAt(i)
                return i
            }
            i++
        }
        return i
    }
}
