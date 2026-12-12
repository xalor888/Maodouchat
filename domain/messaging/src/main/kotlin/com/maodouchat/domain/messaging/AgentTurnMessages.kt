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
        val window = history.takeLast(provider.clampedHistoryLimit())
            .filter { it.role != "system" }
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
