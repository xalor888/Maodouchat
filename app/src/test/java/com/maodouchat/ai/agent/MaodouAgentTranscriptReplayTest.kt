package com.maodouchat.ai.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolHistoryRepair
import com.maodouchat.domain.messaging.AgentTranscript
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProtocolCodec
import com.maodouchat.domain.messaging.LocalAiProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 真实会话记录 → 落盘 → 重新装载 → 三协议请求体。
 *
 * 旧实现只落 tool 结果行、不落 assistant(tool_calls)，所以「用过一次工具再追问」
 * 时历史里是孤立 tool 行，OpenAI / Anthropic / Responses 都会 400。这里覆盖的
 * 就是这条断链，断言最终请求体里每个 tool 结果都能找到所属的 tool_call。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentTranscriptReplayTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private val provider = LocalAiProvider(
        id = "p", name = "n", baseUrl = "https://example.invalid/v1",
        apiKey = "k", model = "m"
    )

    @Before
    fun setUp() {
        MaodouAgentService.messages.clear()
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.streamingText.value = ""
        MaodouAgentService.errorMessage.value = null
    }

    @After
    fun tearDown() {
        MaodouAgentService.messages.clear()
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
    }

    private fun roundTrip(messages: List<AgentChatMessage>): List<AgentChatMessage> {
        val session = AgentSession(id = "s1", title = "t", createdAt = 0L, messages = messages)
        val encoded = AgentSessionCodec.encodeSessions(listOf(session))
        return AgentSessionCodec.parseSessions(encoded).single().messages
    }

    private fun toolCallIds(body: JSONObject, protocol: LocalAiProtocol): List<String> {
        val ids = mutableListOf<String>()
        when (protocol) {
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> {
                val messages = body.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val row = messages.getJSONObject(i)
                    if (row.optString("role") == "assistant") {
                        val calls = row.optJSONArray("tool_calls") ?: continue
                        for (j in 0 until calls.length()) {
                            ids += calls.getJSONObject(j).optString("id")
                        }
                    }
                }
            }
            LocalAiProtocol.ANTHROPIC_MESSAGES -> {
                val messages = body.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val content = messages.getJSONObject(i).opt("content")
                    if (content !is org.json.JSONArray) continue
                    for (j in 0 until content.length()) {
                        val block = content.getJSONObject(j)
                        if (block.optString("type") == "tool_use") ids += block.optString("id")
                    }
                }
            }
            LocalAiProtocol.OPENAI_RESPONSES -> {
                val input = body.getJSONArray("input")
                for (i in 0 until input.length()) {
                    val row = input.getJSONObject(i)
                    if (row.optString("type") == "function_call") ids += row.optString("call_id")
                }
            }
        }
        return ids
    }

    private fun toolResultIds(body: JSONObject, protocol: LocalAiProtocol): List<String> {
        val ids = mutableListOf<String>()
        when (protocol) {
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS -> {
                val messages = body.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val row = messages.getJSONObject(i)
                    if (row.optString("role") == "tool") ids += row.optString("tool_call_id")
                }
            }
            LocalAiProtocol.ANTHROPIC_MESSAGES -> {
                val messages = body.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val content = messages.getJSONObject(i).opt("content")
                    if (content !is org.json.JSONArray) continue
                    for (j in 0 until content.length()) {
                        val block = content.getJSONObject(j)
                        if (block.optString("type") == "tool_result") ids += block.optString("tool_use_id")
                    }
                }
            }
            LocalAiProtocol.OPENAI_RESPONSES -> {
                val input = body.getJSONArray("input")
                for (i in 0 until input.length()) {
                    val row = input.getJSONObject(i)
                    if (row.optString("type") == "function_call_output") ids += row.optString("call_id")
                }
            }
        }
        return ids
    }

    @Test
    fun `service records a paired tool transcript and persists it`() {
        val call = AgentToolCall("c1", "list_chats", "{}")
        assertTrue(AgentTranscript.toolRequested(MaodouAgentService.messages, call))
        AgentTranscript.toolFinished(MaodouAgentService.messages, "list_chats", "c1\tAlice", "c1", "{}")
        assertEquals(listOf("assistant", "tool"), MaodouAgentService.messages.map { it.role })
        assertEquals(listOf(call), MaodouAgentService.messages.first().toolCalls)
        assertEquals("c1", MaodouAgentService.messages.last().toolCallId)
    }

    @Test
    fun `persisted transcript replays as a valid request for all three protocols`() {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "列出会话"))
        AgentTranscript.toolFinished(messages, "list_chats", "c1\tAlice", "c1", "{}")
        messages += AgentChatMessage(role = "assistant", content = "你有 1 个会话")
        messages += AgentChatMessage(role = "user", content = "再查联系人")
        AgentTranscript.toolFinished(messages, "get_contacts", "u1\tBob", "c2", "{}")

        val replayed = roundTrip(messages)
        assertEquals(messages, replayed)

        listOf(
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
            LocalAiProtocol.ANTHROPIC_MESSAGES,
            LocalAiProtocol.OPENAI_RESPONSES
        ).forEach { protocol ->
            val body = when (protocol) {
                LocalAiProtocol.OPENAI_CHAT_COMPLETIONS ->
                    LocalAiProtocolCodec.chatCompletionsBody(provider, replayed, null, false)
                LocalAiProtocol.ANTHROPIC_MESSAGES ->
                    LocalAiProtocolCodec.anthropicBody(provider, replayed, null, false)
                LocalAiProtocol.OPENAI_RESPONSES ->
                    LocalAiProtocolCodec.responsesBody(provider, replayed, null, false)
            }
            val calls = toolCallIds(body, protocol)
            val results = toolResultIds(body, protocol)
            assertEquals("protocol=$protocol calls", listOf("c1", "c2"), calls)
            assertEquals("protocol=$protocol results", listOf("c1", "c2"), results)
        }
    }

    @Test
    fun `legacy transcript without assistant calls is repaired before sending`() {
        val legacy = listOf(
            AgentChatMessage(role = "user", content = "列出会话"),
            AgentChatMessage(role = "tool", content = "c1\tAlice", toolName = "list_chats"),
            AgentChatMessage(role = "assistant", content = "你有 1 个会话"),
            AgentChatMessage(role = "user", content = "再问一句")
        )
        val repaired = AgentToolHistoryRepair.repair(legacy)
        assertTrue(repaired.none { it.role == "tool" })
        val body = LocalAiProtocolCodec.chatCompletionsBody(
            provider, repaired, null, false
        )
        assertEquals(emptyList<String>(), toolResultIds(body, LocalAiProtocol.OPENAI_CHAT_COMPLETIONS))
        assertNotNull(body.getJSONArray("messages"))
    }
}
