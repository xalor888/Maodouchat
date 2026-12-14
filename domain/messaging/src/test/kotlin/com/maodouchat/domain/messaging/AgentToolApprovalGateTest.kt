package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 审批卡不能只在 UI 层成立：直接构造 AgentSessionEngine 并塞一个 approvedCall，
 * 旧实现会无条件执行 send/delete 这类副作用工具——等于没有审批。
 */
class AgentToolApprovalGateTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m"
    )

    @Test
    fun `write call passed as approved without a token is refused`() = runBlocking {
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_1"
            }
        )
        val events = engine.runTurn(
            provider,
            emptyList(),
            "发一句",
            null,
            approvedCall = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        ).toList()

        assertEquals(0, executed, "a write tool ran without any approval")
        assertTrue(events.single() is AgentTurnEvent.Failed)
        assertEquals("该操作未获用户批准，已停止执行", (events.single() as AgentTurnEvent.Failed).message)
    }

    @Test
    fun `read call passed as approved still runs without a token`() = runBlocking {
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("done") },
            executeTool = { _, _ ->
                executed++
                "c1\tAlice\thi"
            }
        )
        val events = engine.runTurn(
            provider,
            emptyList(),
            "列出会话",
            null,
            approvedCall = AgentToolCall("c1", "list_chats", "{}")
        ).toList()

        assertEquals(1, executed)
        assertTrue(events.any { it is AgentTurnEvent.ToolFinished })
    }

    @Test
    fun `approval token is single use`() = runBlocking {
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        val pending = requestPendingApproval(call)

        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_1"
            }
        )
        engine.runTurn(provider, emptyList(), "发一句", null, pending.call, approvalToken = pending.token).toList()
        assertEquals(1, executed)

        val second = engine.runTurn(provider, emptyList(), "发一句", null, pending.call, approvalToken = pending.token).toList()
        assertEquals(1, executed, "the same approval token executed the write twice")
        assertTrue(second.single() is AgentTurnEvent.Failed)
    }

    @Test
    fun `approval token is bound to the exact call`() = runBlocking {
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        val pending = requestPendingApproval(call)
        val other = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-2","text":"hi"}""")

        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_2"
            }
        )
        val events = engine.runTurn(provider, emptyList(), "发一句", null, other, approvalToken = pending.token).toList()

        assertEquals(0, executed, "an approval for chat-1 executed a send to chat-2")
        assertTrue(events.single() is AgentTurnEvent.Failed)
    }

    private suspend fun requestPendingApproval(call: AgentToolCall): PendingAgentApproval {
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Tools(listOf(call), "") },
            executeTool = { _, _ -> error("must not execute before approval") }
        )
        val events = engine.runTurn(provider, emptyList(), "发一句", null).toList()
        val pending = (events.single() as AgentTurnEvent.NeedsApproval).pending
        assertNotNull(pending.token, "approval event must carry a one-time token")
        return pending
    }
}
