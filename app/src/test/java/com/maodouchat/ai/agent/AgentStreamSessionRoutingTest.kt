package com.maodouchat.ai.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentToolCall
import com.maodouchat.domain.messaging.AgentTurnEvent
import com.maodouchat.domain.messaging.PendingAgentApproval
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 流式回复的会话归属。
 *
 * 现场：`switchSession` 只是 `messages.clear()` + 换一份列表，但上一轮的 `turnJob`
 * 还在往同一个 `messages` / `streamingText` 里写。用户在 A 会话发问后切到 B，
 * A 的 token 和最终回复会直接串进 B——既串台，又把 A 的内容存进 B 的会话。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentStreamSessionRoutingTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.sessions.addAll(
            listOf(
                AgentSession("s_a", "A", 1L, listOf(AgentChatMessage("user", "问题A"))),
                AgentSession("s_b", "B", 2L, emptyList())
            )
        )
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = "s_a"
        MaodouAgentService.messages.add(AgentChatMessage("user", "问题A"))
        MaodouAgentService.streamingText.value = ""
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.resetSessionScopedState()
    }

    @After
    fun tearDown() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.streamingText.value = ""
        MaodouAgentService.pendingApproval.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.resetSessionScopedState()
    }

    private fun deliver(sessionId: String, event: AgentTurnEvent) = runBlocking {
        MaodouAgentEventSink(MaodouAgentService, app, sessionId).onEvent(event)
    }

    @Test
    fun `tokens from the old session do not appear after switching away`() {
        MaodouAgentService.switchSession(app, "s_b")
        deliver("s_a", AgentTurnEvent.TextDelta("A 的"))
        deliver("s_a", AgentTurnEvent.TextDelta("回复"))
        assertEquals("", MaodouAgentService.streamingText.value)
        assertTrue(MaodouAgentService.messages.none { it.content.contains("A 的") })
    }

    @Test
    fun `the final answer is stored in the session that asked, not the open one`() {
        MaodouAgentService.switchSession(app, "s_b")
        deliver("s_a", AgentTurnEvent.AssistantFinal("A 的最终回复"))
        assertTrue(
            "B 会话不能出现 A 的回复",
            MaodouAgentService.messages.none { it.content == "A 的最终回复" }
        )
        val sessionA = MaodouAgentService.sessions.single { it.id == "s_a" }
        assertTrue(
            "A 的回复必须留在 A 会话里",
            sessionA.messages.any { it.content == "A 的最终回复" }
        )
    }

    @Test
    fun `switching back restores the text streamed while away`() {
        MaodouAgentService.switchSession(app, "s_b")
        deliver("s_a", AgentTurnEvent.TextDelta("A 的"))
        deliver("s_a", AgentTurnEvent.TextDelta("回复"))
        MaodouAgentService.switchSession(app, "s_a")
        assertEquals("A 的回复", MaodouAgentService.streamingText.value)
    }

    @Test
    fun `an approval raised by a background session is not shown in the open one`() {
        MaodouAgentService.switchSession(app, "s_b")
        val call = AgentToolCall("c1", "send_text_message", """{"chatId":"chat-1","text":"hi"}""")
        deliver(
            "s_a",
            AgentTurnEvent.NeedsApproval(PendingAgentApproval(call, "发送 hi"))
        )
        assertNull("B 里不能冒出 A 的审批卡", MaodouAgentService.pendingApproval.value)
        MaodouAgentService.switchSession(app, "s_a")
        assertEquals(call, MaodouAgentService.pendingApproval.value?.call)
    }

    @Test
    fun `a background failure does not stop the open session`() {
        MaodouAgentService.switchSession(app, "s_b")
        MaodouAgentService.ballState.value = BallState.RUNNING
        deliver("s_a", AgentTurnEvent.Failed("A 挂了"))
        assertEquals(BallState.RUNNING, MaodouAgentService.ballState.value)
        assertNull(MaodouAgentService.errorMessage.value)
    }
}
