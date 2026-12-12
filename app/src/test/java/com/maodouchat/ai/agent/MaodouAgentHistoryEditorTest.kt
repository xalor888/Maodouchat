package com.maodouchat.ai.agent

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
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
class MaodouAgentHistoryEditorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val messages = mutableStateListOf<AgentChatMessage>()
    private val sessions = mutableStateListOf<AgentSession>()
    private val currentId = mutableStateOf<String?>("s1")
    private val ballState = mutableStateOf(BallState.IDLE)

    @Before
    fun setUp() {
        messages.clear()
        messages.addAll(
            listOf(
                AgentChatMessage(role = "user", content = "q1"),
                AgentChatMessage(role = "assistant", content = "a1")
            )
        )
        sessions.clear()
        sessions.add(
            AgentSession(
                id = "s1",
                title = "q1",
                createdAt = 1L,
                messages = messages.toList()
            )
        )
        currentId.value = "s1"
        ballState.value = BallState.IDLE
        mockkObject(MaodouAgentService)
        every { MaodouAgentService.messages } returns messages
        every { MaodouAgentService.sessions } returns sessions
        every { MaodouAgentService.currentSessionId } returns currentId
        every { MaodouAgentService.ballState } returns ballState
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiProviderStore)
        unmockkObject(MaodouAgentService)
    }

    @Test
    fun `clearing removes messages but keeps the session with default title`() {
        assertTrue(MaodouAgentHistoryEditor.clear(app))
        assertTrue(messages.isEmpty())
        assertEquals(1, sessions.size)
        assertEquals(AgentSessionTitlePolicy.DEFAULT_TITLE, sessions[0].title)
        assertTrue(sessions[0].messages.isEmpty())
    }

    @Test
    fun `clearing an empty conversation reports nothing to do`() {
        messages.clear()
        assertFalse(MaodouAgentHistoryEditor.clear(app))
    }

    @Test
    fun `clearing is rejected while a turn is running`() {
        ballState.value = BallState.RUNNING
        assertFalse(MaodouAgentHistoryEditor.clear(app))
        assertEquals(2, messages.size)
        assertEquals("q1", sessions[0].title)
    }
}
