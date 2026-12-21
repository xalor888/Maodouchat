package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 失败可见性：可重试 vs 不可重试要分清；重试复用同一 tool_call id，
 * 副作用工具不能执行第二遍。
 */
class AgentFailureRetryPolicyTest {

    @Test
    fun `network rate limit timeout and 5xx are retryable`() {
        listOf(
            "模型接口 网络不可用: failed to connect to api.openai.com",
            "模型接口 429: {\"error\":\"rate limit\"}",
            "模型接口 504: gateway timeout",
            "模型接口 500: {\"error\":\"boom\"}",
            "SocketTimeoutException: read timed out"
        ).forEach { message ->
            val failure = AgentFailureRetryPolicy.classify(message)
            assertTrue(failure.retryable, "应该可重试：$message → ${failure.kind}")
        }
    }

    @Test
    fun `auth and misconfiguration are not retryable`() {
        listOf(
            "模型接口 401: invalid api key",
            AgentServiceMessagePolicy.AI_NOT_ENABLED,
            AgentServiceMessagePolicy.MISSING_PROVIDER
        ).forEach { message ->
            val failure = AgentFailureRetryPolicy.classify(message)
            assertFalse(failure.retryable, "不应该可重试：$message → ${failure.kind}")
        }
    }

    @Test
    fun `call key prefers call id and falls back to name plus arguments`() {
        val withId = AgentToolCall("c1", "send_text_message", """{"chatId":"x"}""")
        assertEquals("c1", AgentFailureRetryPolicy.callKey(withId))
        val withoutId = AgentToolCall("", "send_text_message", """{"chatId":"x"}""")
        assertEquals("send_text_message|{\"chatId\":\"x\"}", AgentFailureRetryPolicy.callKey(withoutId))
    }

    @Test
    fun `already executed call is replayed not re-run`() {
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"x","text":"hi"}""")
        val history = listOf(
            AgentChatMessage("user", "发一句"),
            AgentChatMessage("assistant", "", toolCalls = listOf(call)),
            AgentChatMessage("tool", "已发送", toolCallId = "c1", toolName = "send_text_message")
        )
        val existing = AgentFailureRetryPolicy.alreadyExecuted(call, history)
        assertNotNull(existing)
        assertEquals("已发送", existing.content)

        val fresh = AgentToolCall("c2", "send_text_message", """{"chatId":"x","text":"hi"}""")
        assertNull(AgentFailureRetryPolicy.alreadyExecuted(fresh, history))
    }

    @Test
    fun `retry reuses the last user message instead of appending a second one`() {
        val history = listOf(
            AgentChatMessage("user", "第一句"),
            AgentChatMessage("assistant", "答"),
            AgentChatMessage("user", "第二句")
        )
        assertEquals("第二句", AgentFailureRetryPolicy.retryUserText(history, "fallback"))
        assertEquals("fallback", AgentFailureRetryPolicy.retryUserText(emptyList(), "fallback"))
    }

    @Test
    fun `retry repairs a half written tool call before resending`() {
        val call = AgentToolCall("c1", "list_chats", "{}")
        val broken = listOf(
            AgentChatMessage("user", "列会话"),
            AgentChatMessage("assistant", "", toolCalls = listOf(call))
        )
        val repaired = AgentFailureRetryPolicy.prepareRetry(broken)
        assertEquals(listOf("user", "assistant", "tool"), repaired.map { it.role })
        assertEquals("c1", repaired.last().toolCallId)
    }

    @Test
    fun `engine replays an executed side effect instead of running it twice`() = runBlocking {
        val provider = LocalAiProvider(
            id = "p", name = "n", baseUrl = "https://example.invalid",
            apiKey = "k", model = "m"
        )
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"x","text":"hi"}""")
        var executed = 0
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, messages, _, _ ->
                round++
                if (round == 1) {
                    // 重试时模型又要求执行同一个 callId。
                    LocalAiCompletion.Tools(listOf(call), "")
                } else {
                    assertTrue(
                        messages.any { it.role == "tool" && it.toolCallId == "c1" && it.content == "已发送" },
                        "重试必须把已执行结果放回上下文"
                    )
                    LocalAiCompletion.Text("已发送")
                }
            },
            executeTool = { name, _ ->
                executed++
                assertEquals("send_text_message", name)
                "已发送"
            }
        )
        val history = listOf(
            AgentChatMessage("user", "发一句"),
            AgentChatMessage("assistant", "", toolCalls = listOf(call)),
            AgentChatMessage("tool", "已发送", toolCallId = "c1", toolName = "send_text_message")
        )
        val events = engine.runTurn(
            provider = provider,
            history = history,
            userText = "发一句",
            styleHint = null,
            approvedCall = call,
            approvalToken = AgentApprovalRegistry.issue(call)
        ).toList()

        assertEquals(0, executed, "已执行过的副作用工具重试时不能再执行")
        assertTrue(events.last() is AgentTurnEvent.AssistantFinal)
    }
}
