package com.maodouchat.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentToolCardPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 工具卡片的参数来自同一 callId 的 assistant 行；卡片状态来自结果行。
 * 这条链路断了，卡片就只剩工具名，用户看不出这次调用传了什么。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentToolCardArgumentsTest {

    @Before
    fun setUp() {
        MaodouAgentService.messages.clear()
    }

    @After
    fun tearDown() {
        MaodouAgentService.messages.clear()
    }

    @Test
    fun `arguments are resolved from the matching assistant call`() {
        MaodouAgentService.messages.add(
            AgentChatMessage(
                role = "assistant",
                content = "",
                toolCalls = listOf(AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}"""))
            )
        )
        MaodouAgentService.messages.add(
            AgentChatMessage(role = "tool", content = "Queued", toolCallId = "c1", toolName = "send_text_message")
        )
        assertEquals(
            """{"chatId":"chat-1","text":"hi"}""",
            MaodouAgentService.argumentsFor("c1")
        )
    }

    @Test
    fun `missing or blank call id resolves to empty arguments`() {
        assertEquals("", MaodouAgentService.argumentsFor(null))
        assertEquals("", MaodouAgentService.argumentsFor(""))
        assertEquals("", MaodouAgentService.argumentsFor("nope"))
    }

    @Test
    fun `failed tool result is classified and offers retry`() {
        val message = AgentChatMessage(
            role = "tool",
            content = "Error: not signed in",
            toolCallId = "c1",
            toolName = "list_chats"
        )
        assertEquals(AgentToolCardPolicy.Status.FAILURE, AgentToolCardPolicy.statusOf(message))
        assertEquals(true, AgentToolCardPolicy.showRetry(message))
    }
}
