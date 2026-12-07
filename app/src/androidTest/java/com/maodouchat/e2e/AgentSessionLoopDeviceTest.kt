package com.maodouchat.e2e

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.agent.LocalAiProviderStore
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolHistoryRepair
import com.maodouchat.domain.messaging.LocalAiCompletion
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.LocalAiProtocolCodec
import com.maodouchat.network.TokenManager
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机/模拟器闭环：一句话 → 多步工具调用 → 审批 → 结果 → 追问回放。
 *
 * 模型调用用 [MaodouAgentService.completeOverride] 注入，工具执行走真实
 * [AgentToolHost]（未登录时返回 `Error: not signed in`，同样是有效结果），
 * 因此不需要 API Key 与外网，也能验证「断链」确实修好：
 * 工具调用后继续追问时，发给模型的请求体里每个 tool 结果都必须有配对的 tool_call。
 */
@RunWith(AndroidJUnit4::class)
class AgentSessionLoopDeviceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tokenManager = TokenManager.getInstance(context)
    private var previousUserId: String? = null
    private var previousActiveProvider: String? = null

    @Before
    fun setUp() {
        previousUserId = tokenManager.getUserId()
        if (previousUserId.isNullOrBlank()) tokenManager.saveUserId("device-test-${UUID.randomUUID()}")
        tokenManager.getUserId()?.let { AiPrivacyPreferences.enableAllDefaults(context) }
        previousActiveProvider = LocalAiProviderStore.activeProvider(context)?.id
        LocalAiProviderStore.upsertProvider(
            context,
            LocalAiProvider(
                id = "device-test-provider",
                name = "device-test",
                baseUrl = "http://127.0.0.1:9/v1",
                apiKey = "test-key",
                model = "test-model"
            )
        )
        MaodouAgentService.messages.clear()
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        MaodouAgentService.streamingText.value = ""
    }

    @After
    fun tearDown() {
        MaodouAgentService.completeOverride = null
        MaodouAgentService.messages.clear()
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.errorMessage.value = null
        LocalAiProviderStore.deleteProvider(context, "device-test-provider")
        previousActiveProvider?.let { LocalAiProviderStore.setActive(context, it) }
        if (previousUserId.isNullOrBlank()) {
            tokenManager.clear()
        } else if (previousUserId != tokenManager.getUserId()) {
            tokenManager.saveUserId(previousUserId!!)
        }
    }

    private suspend fun awaitTurn() {
        withTimeout(20_000) { MaodouAgentService.awaitIdleForTest() }
    }

    @Test
    fun oneSentenceMultiStepToolsApprovalAndResult(): Unit = runBlocking {
        var round = 0
        MaodouAgentService.completeOverride = { _, _, _ ->
            round++
            when (round) {
                1 -> LocalAiCompletion.Tools(
                    listOf(
                        AgentToolCall("call-list", "list_chats", "{}"),
                        AgentToolCall(
                            "call-send",
                            "send_text_message",
                            """{"chatId":"chat-1","text":"你好"}"""
                        )
                    ),
                    ""
                )
                // 审批后 resume 轮：只读工具与已批准的写操作都执行完，模型收尾。
                else -> LocalAiCompletion.Text("已执行：先列出会话，再发消息。")
            }
        }

        MaodouAgentService.send(context, "先列会话，再给 chat-1 发你好")
        awaitTurn()

        // 只读工具已执行并落盘，写操作停在审批。
        val pending = MaodouAgentService.pendingApproval.value
        assertNotNull("写操作应停在审批", pending)
        assertEquals("send_text_message", pending!!.call.name)
        assertEquals("call-send", pending.call.id)
        assertTrue(
            "只读工具结果应已落盘",
            MaodouAgentService.messages.any { it.role == "tool" && it.toolCallId == "call-list" }
        )
        assertEquals(BallState.PENDING_APPROVAL, MaodouAgentService.ballState.value)

        MaodouAgentService.approvePending(context)
        awaitTurn()

        assertNull(MaodouAgentService.pendingApproval.value)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        val finalText = MaodouAgentService.messages.last { it.role == "assistant" }.content
        assertEquals("已执行：先列出会话，再发消息。", finalText)
        assertTrue(
            "审批后结果应落盘并带 callId",
            MaodouAgentService.messages.any { it.role == "tool" && it.toolCallId == "call-send" }
        )
    }

    @Test
    fun followUpAfterToolCallReplaysAPairedRequest(): Unit = runBlocking {
        val capturedBodies = mutableListOf<List<AgentChatMessage>>()
        var round = 0
        MaodouAgentService.completeOverride = { _, messages, _ ->
            capturedBodies += messages.toList()
            round++
            when (round) {
                1 -> LocalAiCompletion.Tools(
                    listOf(AgentToolCall("call-1", "list_chats", "{}")),
                    ""
                )
                2 -> LocalAiCompletion.Text("你有若干会话。")
                else -> LocalAiCompletion.Text("追问的回答。")
            }
        }

        MaodouAgentService.send(context, "列出会话")
        awaitTurn()
        MaodouAgentService.send(context, "再说一句")
        awaitTurn()

        val followUp = capturedBodies.last()
        // 发给模型的请求体里不允许出现孤立 tool 行。
        val declared = followUp.filter { it.role == "assistant" }.flatMap { it.toolCalls }.map { it.id }.toSet()
        val results = followUp.filter { it.role == "tool" }.mapNotNull { it.toolCallId }
        assertTrue("追问时应带着上一轮工具结果", results.isNotEmpty())
        assertTrue("每个 tool 结果都必须有配对 tool_call：declared=$declared results=$results", declared.containsAll(results))
        assertEquals(
            "修复后的历史本身应是合法请求",
            followUp,
            AgentToolHistoryRepair.repair(followUp)
        )
    }

    @Test
    fun persistedTranscriptSurvivesReloadAsValidProtocolBody(): Unit = runBlocking {
        val messages = mutableListOf(AgentChatMessage(role = "user", content = "列出会话"))
        com.maodouchat.domain.messaging.AgentTranscript.toolFinished(
            messages, "list_chats", "c1\tAlice", "call-1", "{}"
        )
        val session = AgentSession(
            id = "device-session",
            title = "t",
            createdAt = 0L,
            messages = messages
        )
        val encoded = AgentSessionCodec.encodeSessions(listOf(session))
        val decoded = AgentSessionCodec.parseSessions(encoded).single().messages
        assertEquals(messages, decoded)

        val provider = LocalAiProviderStore.activeProvider(context)!!
        val body = LocalAiProtocolCodec.chatCompletionsBody(provider, decoded, null, false)
        val array: JSONArray = body.getJSONArray("messages")
        val declared = mutableSetOf<String>()
        val results = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val row = array.getJSONObject(i)
            when (row.optString("role")) {
                "assistant" -> row.optJSONArray("tool_calls")?.let { calls ->
                    for (j in 0 until calls.length()) declared += calls.getJSONObject(j).getString("id")
                }
                "tool" -> results += row.getString("tool_call_id")
            }
        }
        assertEquals(listOf("call-1"), results)
        assertTrue(declared.containsAll(results))
    }

    @Test
    fun rejectedApprovalStaysPairedAndResumesInput(): Unit = runBlocking {
        MaodouAgentService.completeOverride = { _, _, _ ->
            LocalAiCompletion.Tools(
                listOf(
                    AgentToolCall(
                        "call-send",
                        "send_text_message",
                        """{"chatId":"chat-1","text":"hi"}"""
                    )
                ),
                ""
            )
        }
        MaodouAgentService.send(context, "发一句")
        awaitTurn()
        assertNotNull(MaodouAgentService.pendingApproval.value)
        MaodouAgentService.rejectPending(context)
        assertEquals(BallState.IDLE, MaodouAgentService.ballState.value)
        val rejection = MaodouAgentService.messages.last { it.role == "tool" }
        assertEquals("call-send", rejection.toolCallId)
        assertEquals(
            rejection,
            AgentToolHistoryRepair.repair(MaodouAgentService.messages.toList()).last()
        )
        Unit
    }
}
