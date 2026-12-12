package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 长会话的上下文预算：按「轮」裁剪 + 把更早的轮折叠成一条摘要占位。
 *
 * 硬约束（第 1 轮修的就是它）：裁剪绝不能把 assistant.tool_calls 和对应的 tool 结果
 * 切开——切开的窗口发给上游就是 400。
 */
class AgentSessionHistoryTest {

    private fun provider(contextWindow: Int, maxTokens: Int = 4_096) = LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid",
        apiKey = "k", model = "m",
        contextWindowTokens = contextWindow, maxTokens = maxTokens
    )

    /** 200 轮对话，其中每 7 轮有一次「assistant(tool_calls) + tool 结果」。 */
    private fun longHistory(turns: Int = 200): List<AgentChatMessage> {
        val out = mutableListOf<AgentChatMessage>()
        for (i in 0 until turns) {
            out += AgentChatMessage(role = "user", content = "第 $i 轮：帮我看看会话 $i 里说了什么。" + "补".repeat(120))
            if (i % 7 == 3) {
                val callId = "call_$i"
                out += AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall(callId, "list_chats", "{}"))
                )
                out += AgentChatMessage(
                    role = "tool",
                    content = "会话列表 " + "x".repeat(160),
                    toolCallId = callId,
                    toolName = "list_chats"
                )
                out += AgentChatMessage(role = "assistant", content = "第 $i 轮结论：" + "答".repeat(80))
            } else {
                out += AgentChatMessage(role = "assistant", content = "第 $i 轮结论：" + "答".repeat(80))
            }
        }
        return out
    }

    @Test
    fun `long history is trimmed under budget and keeps a summary placeholder`() {
        val history = longHistory()
        val before = AgentSessionHistory.estimateTokens(history)
        val budgetTokens = 6_000
        assertTrue(before > budgetTokens, "前提：未裁剪的历史必须超预算，实际 $before")

        val result = AgentSessionHistory.trim(history, budgetTokens, keepRecentTurns = 4)

        assertTrue(result.summaryApplied, "超预算时应该折叠出摘要")
        assertTrue(result.droppedMessages > 0)
        assertTrue(
            result.messages.first().content.startsWith(AgentSessionHistory.SUMMARY_MARKER),
            "摘要占位必须在窗口最前面，实际=${result.messages.first().content.take(40)}"
        )
        assertTrue(result.estimatedTokens <= budgetTokens, "裁剪后 ${result.estimatedTokens} 必须 ≤ 预算 $budgetTokens")
        assertTrue(result.estimatedTokens < before / 10, "200 轮必须被显著压缩：$before → ${result.estimatedTokens}")
    }

    @Test
    fun `trim keeps the last N turns verbatim`() {
        val history = longHistory(turns = 40)
        val result = AgentSessionHistory.trim(history, budgetTokens = 3_000, keepRecentTurns = 5)

        val keptTurns = result.messages.drop(1)
        val originalTurns = AgentSessionHistory.splitTurns(history)
        val expectedTail = originalTurns.takeLast(5).flatten()
        assertEquals(expectedTail, keptTurns, "最近 5 轮必须逐字保留")
        assertTrue(result.messages.first().role == "user")
    }

    @Test
    fun `trim never splits an assistant tool call from its tool result`() {
        val history = longHistory(turns = 60)
        val result = AgentSessionHistory.trim(history, budgetTokens = 4_000, keepRecentTurns = 6)

        // 每条 tool 行前必须有一行声明同 id 的 assistant；每个 assistant 声明的 call 必须有结果。
        var pending = mutableSetOf<String>()
        result.messages.drop(1).forEach { row ->
            when (row.role) {
                "assistant" -> {
                    assertTrue(pending.isEmpty(), "assistant 之前不能有未闭合的 tool 调用：$pending")
                    pending = row.toolCalls.map { it.id }.filter { it.isNotBlank() }.toMutableSet()
                }
                "tool" -> {
                    val id = row.toolCallId
                    assertNotNull(id, "tool 行必须带 toolCallId")
                    assertTrue(pending.remove(id), "tool($id) 没有对应的 assistant.tool_calls")
                }
            }
        }
        assertTrue(pending.isEmpty(), "以下 tool_call 没有结果：$pending")
    }

    @Test
    fun `small budget drops oldest turns but never drops the newest`() {
        val history = longHistory(turns = 30)
        val newest = history.takeLast(2)
        val result = AgentSessionHistory.trim(history, budgetTokens = 1_200, keepRecentTurns = 12)

        assertEquals(newest, result.messages.takeLast(2), "最新一轮必须完整保留")
        assertTrue(result.estimatedTokens <= 1_200, "实际 ${result.estimatedTokens}")
    }

    @Test
    fun `history under budget is returned unchanged with no summary`() {
        val history = longHistory(turns = 2)
        val result = AgentSessionHistory.trim(history, budgetTokens = 100_000, keepRecentTurns = 6)
        assertEquals(history, result.messages)
        assertFalse(result.summaryApplied)
        assertEquals(0, result.droppedMessages)
    }

    @Test
    fun `a single oversized tool result is hard-capped instead of blowing the budget`() {
        val history = listOf(
            AgentChatMessage(role = "user", content = "看下这个会话"),
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "get_chat_history", "{}"))
            ),
            AgentChatMessage(role = "tool", content = "y".repeat(200_000), toolCallId = "c1", toolName = "get_chat_history"),
            AgentChatMessage(role = "assistant", content = "看完了")
        )
        val result = AgentSessionHistory.trim(history, budgetTokens = 2_000, keepRecentTurns = 6)
        assertTrue(result.estimatedTokens <= 2_000, "实际 ${result.estimatedTokens}")
        assertTrue(result.messages.any { it.role == "tool" && it.toolCallId == "c1" }, "截断后配对仍在")
        assertTrue(result.messages.any { it.role == "assistant" && it.content == "看完了" })
    }

    @Test
    fun `engine completes a tool round on a trimmed 200 turn history`() = runBlocking {
        val history = longHistory()
        val budgetTokens = 6_000
        var observedHistoryTokens = -1
        var executed = 0
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, messages, _, _ ->
                observedHistoryTokens = AgentSessionHistory.estimateTokens(messages)
                assertTrue(
                    observedHistoryTokens <= budgetTokens + AgentSessionHistory.systemPromptAllowance(messages),
                    "发给模型的消息必须在预算内，实际 $observedHistoryTokens"
                )
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(listOf(AgentToolCall("c_live", "list_chats", "{}")), "")
                } else {
                    LocalAiCompletion.Text("一共 1 个会话")
                }
            },
            executeTool = { name, _ ->
                executed++
                assertEquals("list_chats", name)
                "Alice\tchat-1"
            }
        )
        val events = engine.runTurn(
            provider = provider(contextWindow = budgetTokens + 4_096, maxTokens = 4_096),
            history = history,
            userText = "再看看会话",
            styleHint = null
        ).toList()

        assertEquals(1, executed, "裁剪后仍要能执行一次工具调用")
        assertTrue(events.any { it is AgentTurnEvent.ToolFinished && it.name == "list_chats" })
        assertTrue(events.last() is AgentTurnEvent.AssistantFinal)
        assertTrue(observedHistoryTokens > 0)
    }
}
