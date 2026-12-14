package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 杀进程恢复：工具执行到一半进程被杀，重启后同一轮次重放，
 * 已落库的副作用工具绝不能执行第二遍。
 *
 * 现场：`MaodouAgentService` 只在 `AssistantFinal` 时 `persist`；工具结果在内存
 * `messages` 里，进程一死全丢。恢复时引擎拿不到「这个 callId 已执行过」，于是把
 * `send_text_message` 再发一遍。
 *
 * 这里的 [ToolReceiptLedger] 模拟持久化台账：执行前先查，执行后立刻写。
 */
class AgentToolReceiptResumeTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m"
    )

    @Test
    fun `resumed turn replays a persisted side effect instead of running it again`() = runBlocking {
        val ledger = ToolReceiptLedger()
        // 第一次运行：进程在工具执行完、结果落库后被杀（没有 AssistantFinal）。
        ledger.record(
            ToolReceipt(
                callId = "c1",
                toolName = "send_text_message",
                argumentsJson = """{"chatId":"chat-1","text":"hi"}""",
                result = "Queued m_1",
                executedAt = 1_000L
            )
        )
        var executed = 0
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(
                        listOf(AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")),
                        ""
                    )
                } else {
                    LocalAiCompletion.Text("已发送")
                }
            },
            executeTool = { _, _ ->
                executed++
                "Queued m_2"
            },
            receipts = ledger
        )
        val events = engine.runTurn(provider, emptyList(), "发一句你好", null).toList()
        assertEquals(0, executed, "已执行过的副作用工具不能重跑")
        val finished = events.filterIsInstance<AgentTurnEvent.ToolFinished>().single()
        assertTrue(finished.result.contains("Queued m_1"))
        assertEquals("已发送", (events.last() as AgentTurnEvent.AssistantFinal).text)
    }

    @Test
    fun `read-only tools are re-run on resume because they have no side effects`() = runBlocking {
        val ledger = ToolReceiptLedger()
        ledger.record(
            ToolReceipt(
                callId = "c1",
                toolName = "list_chats",
                argumentsJson = "{}",
                result = "stale",
                executedAt = 1_000L
            )
        )
        var executed = 0
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "list_chats", "{}")), "")
                } else {
                    LocalAiCompletion.Text("done")
                }
            },
            executeTool = { _, _ ->
                executed++
                "fresh"
            },
            receipts = ledger
        )
        engine.runTurn(provider, emptyList(), "列出会话", null).toList()
        assertEquals(1, executed, "只读工具重跑无副作用，应拿最新结果")
    }

    @Test
    fun `an approved side effect records a completed receipt`() = runBlocking {
        val ledger = ToolReceiptLedger()
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_1"
            },
            receipts = ledger
        )
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        engine.runTurn(
            provider,
            emptyList(),
            "发一句",
            null,
            approvedCall = call,
            approvalToken = AgentApprovalRegistry.issue(call)
        ).toList()
        assertEquals(1, executed)
        val receipt = ledger.receiptFor("send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        assertTrue(receipt != null, "副作用工具执行后必须落台账")
        assertEquals(ToolReceipt.State.COMPLETED, receipt?.state)
        assertEquals("Queued m_1", receipt?.result)
    }

    @Test
    fun `an approved side effect with a completed receipt is not executed again`() = runBlocking {
        val ledger = ToolReceiptLedger()
        ledger.record(
            ToolReceipt(
                callId = "c1",
                toolName = "send_text_message",
                argumentsJson = """{"chatId":"chat-1","text":"hi"}""",
                result = "Queued m_1"
            )
        )
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_2"
            },
            receipts = ledger
        )
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        val events = engine.runTurn(
            provider,
            emptyList(),
            "发一句",
            null,
            approvedCall = call,
            approvalToken = AgentApprovalRegistry.issue(call)
        ).toList()
        assertEquals(0, executed)
        val finished = events.filterIsInstance<AgentTurnEvent.ToolFinished>().single()
        assertTrue(finished.result.contains("Queued m_1"))
    }

    @Test
    fun `a started-only receipt is reported as indeterminate and never re-executed`() = runBlocking {
        val ledger = ToolReceiptLedger()
        ledger.record(
            ToolReceipt(
                callId = "c1",
                toolName = "send_text_message",
                argumentsJson = "{}",
                result = "",
                state = ToolReceipt.State.STARTED
            )
        )
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Text("ok") },
            executeTool = { _, _ ->
                executed++
                "Queued m_2"
            },
            receipts = ledger
        )
        val call = AgentToolCall("c1", "send_text_message", "{}")
        val events = engine.runTurn(
            provider,
            emptyList(),
            "发一句",
            null,
            approvedCall = call,
            approvalToken = AgentApprovalRegistry.issue(call)
        ).toList()
        assertEquals(0, executed, "结果未知的副作用工具不能重跑")
        val finished = events.filterIsInstance<AgentTurnEvent.ToolFinished>().single()
        assertTrue(finished.result.contains("may have already executed"))
    }

    @Test
    fun `ledger survives a simulated process restart`() = runBlocking {
        val backing = mutableMapOf<String, ToolReceipt>()
        val before = ToolReceiptLedger(backing)
        before.record(ToolReceipt("c1", "send_text_message", "{}", "Queued m_1", executedAt = 1L))
        // 「重启」：新的对象，但读同一份落盘 map。
        val after = ToolReceiptLedger(backing)
        assertEquals("Queued m_1", after.receiptFor("send_text_message", "{}")?.result)
    }

    @Test
    fun `a pending approval is recorded and comes back after a restart instead of auto-running`() = runBlocking {
        val ledger = ToolReceiptLedger()
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Tools(listOf(call), "") },
            executeTool = { _, _ -> error("must not execute without approval") },
            receipts = ledger
        )
        val first = engine.runTurn(provider, emptyList(), "发一句", null, turnKey = "s1#1").toList()
        assertTrue(first.single() is AgentTurnEvent.NeedsApproval)
        assertEquals(1, ledger.pendingApprovals("s1#1").size, "审批卡必须落盘，杀进程后能恢复")

        var executed = 0
        val afterRestart = AgentSessionEngine(
            complete = { _, _, _, _ -> LocalAiCompletion.Tools(listOf(call), "") },
            executeTool = { _, _ ->
                executed++
                "Queued m_1"
            },
            receipts = ToolReceiptLedger(ledger.backingSnapshot())
        )
        val again = afterRestart.runTurn(provider, emptyList(), "发一句", null, turnKey = "s1#1").toList()
        assertEquals(0, executed, "只弹过审批卡、没批准过的工具不能自己跑")
        assertTrue(again.single() is AgentTurnEvent.NeedsApproval)
    }

    @Test
    fun `the same command in a later turn still executes`() = runBlocking {
        val ledger = ToolReceiptLedger()
        var executed = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                LocalAiCompletion.Tools(
                    listOf(AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")),
                    ""
                )
            },
            executeTool = { _, _ ->
                executed++
                "Queued"
            },
            receipts = ledger
        )
        engine.runTurn(provider, emptyList(), "发一句", null, turnKey = "s1#1").let { flow ->
            flow.collect { if (it is AgentTurnEvent.NeedsApproval) Unit }
        }
        // 下一轮用户真的又要发同一句：不能因为上一轮发过就吞掉。
        val second = engine.runTurn(provider, emptyList(), "再发一次", null, turnKey = "s1#2").toList()
        assertTrue(second.any { it is AgentTurnEvent.NeedsApproval })
        assertEquals(0, executed)
    }
}
