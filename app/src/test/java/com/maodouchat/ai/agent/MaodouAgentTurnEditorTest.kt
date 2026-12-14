package com.maodouchat.ai.agent

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import io.mockk.every
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.Runs
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentTurnEditorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val messages = mutableStateListOf<AgentChatMessage>()
    private val sessions = mutableStateListOf<AgentSession>()
    private val currentId = mutableStateOf<String?>("s1")
    private val ballState = mutableStateOf(BallState.IDLE)

    private fun user(text: String) = AgentChatMessage(role = "user", content = text)
    private fun assistant(text: String) = AgentChatMessage(role = "assistant", content = text)
    private fun tool(text: String) = AgentChatMessage(role = "tool", content = text, toolName = "search")

    @Before
    fun setUp() {
        messages.clear()
        messages.addAll(listOf(user("q1"), assistant("a1"), user("q2"), tool("r"), assistant("a2")))
        sessions.clear()
        sessions.add(AgentSession(id = "s1", title = "t", createdAt = 1L, messages = messages.toList()))
        currentId.value = "s1"
        ballState.value = BallState.IDLE
        mockkObject(MaodouAgentService)
        every { MaodouAgentService.messages } returns messages
        every { MaodouAgentService.sessions } returns sessions
        every { MaodouAgentService.currentSessionId } returns currentId
        every { MaodouAgentService.ballState } returns ballState
        every { MaodouAgentService.send(any(), any()) } just Runs
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiProviderStore)
        unmockkObject(MaodouAgentService)
    }

    @Test
    fun `regenerate truncates the turn and resends the original question`() {
        val target = messages.last()
        assertTrue(MaodouAgentTurnEditor.regenerate(app, target))
        assertEquals(listOf(user("q1"), assistant("a1")), messages.toList())
        assertEquals(2, sessions.first().messages.size)
        verify(exactly = 1) { MaodouAgentService.send(app, "q2") }
    }

    @Test
    fun `regenerate is rejected while a turn is running`() {
        ballState.value = BallState.RUNNING
        assertFalse(MaodouAgentTurnEditor.regenerate(app, messages.last()))
        assertEquals(5, messages.size)
        verify(exactly = 0) { MaodouAgentService.send(any(), any()) }
    }

    @Test
    fun `edit and resend drops the edited turn and everything after it`() {
        assertTrue(MaodouAgentTurnEditor.editAndResend(app, messages[2], "  q2 fixed  "))
        assertEquals(listOf(user("q1"), assistant("a1")), messages.toList())
        verify(exactly = 1) { MaodouAgentService.send(app, "q2 fixed") }
    }

    @Test
    fun `edit and resend rejects blank text without touching history`() {
        assertFalse(MaodouAgentTurnEditor.editAndResend(app, messages[2], "   "))
        assertEquals(5, messages.size)
        verify(exactly = 0) { MaodouAgentService.send(any(), any()) }
    }
}
