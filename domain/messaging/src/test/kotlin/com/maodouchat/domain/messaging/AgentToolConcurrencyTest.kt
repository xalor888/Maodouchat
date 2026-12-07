package com.maodouchat.domain.messaging

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 一轮里模型一次返回多个 tool_use 时的执行语义。
 *
 * 现场：引擎 `for (call in result.calls)` 串行执行，三个各 200ms 的只读工具要 600ms，
 * 而它们互不依赖；同时单个工具没有任何超时——一个卡死的工具会把整轮永远挂住。
 */
class AgentToolConcurrencyTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m"
    )

    @Test
    fun `independent read tools in one round run concurrently`() = runTest {
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(
                        listOf(
                            AgentToolCall("c1", "list_chats", "{}"),
                            AgentToolCall("c2", "get_chat_history", """{"chatId":"chat-1"}"""),
                            AgentToolCall("c3", "get_contacts", "{}")
                        ),
                        ""
                    )
                } else {
                    LocalAiCompletion.Text("done")
                }
            },
            executeTool = { name, _ ->
                delay(200)
                "result-$name"
            }
        )
        val startedAt = currentTime
        engine.runTurn(provider, emptyList(), "查三个", null).toList()
        val elapsed = currentTime - startedAt
        assertTrue(elapsed < 400, "三个 200ms 的只读工具应并发完成，实际耗时 ${elapsed}ms（串行是 600ms）")
    }

    @Test
    fun `results keep the model's call order even though they finish out of order`() = runTest {
        var round = 0
        val seenToolMessages = mutableListOf<List<AgentChatMessage>>()
        val engine = AgentSessionEngine(
            complete = { _, messages, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(
                        listOf(
                            AgentToolCall("c1", "list_chats", "{}"),
                            AgentToolCall("c2", "get_contacts", "{}")
                        ),
                        ""
                    )
                } else {
                    seenToolMessages += messages.filter { it.role == "tool" }
                    LocalAiCompletion.Text("done")
                }
            },
            executeTool = { name, _ ->
                // 后发的先回，验证结果不是按完成顺序拼的。
                if (name == "list_chats") delay(200) else delay(20)
                "result-$name"
            }
        )
        engine.runTurn(provider, emptyList(), "查两个", null).toList()
        val toolRows = seenToolMessages.single()
        assertEquals(listOf("c1", "c2"), toolRowIds(toolRows))
        assertEquals(listOf("result-list_chats", "result-get_contacts"), toolRows.map { it.content })
    }

    @Test
    fun `a hung tool times out instead of hanging the whole turn`() = runTest {
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "list_chats", "{}")), "")
                } else {
                    LocalAiCompletion.Text("工具超时了")
                }
            },
            executeTool = { _, _ -> awaitCancellation() }
        )
        val events = engine.runTurn(provider, emptyList(), "列出会话", null).toList()
        val finished = events.filterIsInstance<AgentTurnEvent.ToolFinished>().single()
        assertTrue(finished.result.contains("timed out"), "超时要作为工具结果回填：${finished.result}")
        assertEquals("工具超时了", (events.last() as AgentTurnEvent.AssistantFinal).text)
    }

    @Test
    fun `a timed out call is written back under the same tool_call id`() = runTest {
        var round = 0
        var toolRows: List<AgentChatMessage> = emptyList()
        val engine = AgentSessionEngine(
            complete = { _, messages, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "list_chats", "{}")), "")
                } else {
                    toolRows = messages.filter { it.role == "tool" }
                    LocalAiCompletion.Text("done")
                }
            },
            executeTool = { _, _ -> awaitCancellation() }
        )
        engine.runTurn(provider, emptyList(), "列出会话", null).toList()
        assertEquals(listOf("c1"), toolRowIds(toolRows), "超时结果必须挂在原 call id 上，重试才不会断链")
    }

    private fun toolRowIds(rows: List<AgentChatMessage>): List<String> = rows.map { it.toolCallId.orEmpty() }
}
