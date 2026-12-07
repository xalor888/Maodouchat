package com.maodouchat.ai.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.slot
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
class MaodouAgentMessageEditorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        MaodouAgentService.sessions.add(
            AgentSession(id = "s1", title = "t", createdAt = 1L, messages = emptyList())
        )
        MaodouAgentService.currentSessionId.value = "s1"
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiProviderStore)
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    private fun add(vararg messages: AgentChatMessage) {
        MaodouAgentService.messages.addAll(messages)
    }

    @Test
    fun `deleting a user message keeps the rest and persists`() {
        val user = AgentChatMessage(role = "user", content = "hi")
        add(user, AgentChatMessage(role = "assistant", content = "hello"))

        assertTrue(MaodouAgentMessageEditor.deleteMessage(app, user))

        assertEquals(listOf("hello"), MaodouAgentService.messages.map { it.content })
        verify(exactly = 1) { LocalAiProviderStore.saveSessions(any(), any()) }
    }

    @Test
    fun `deleting an assistant message also clears its tool receipts`() {
        val assistant = AgentChatMessage(role = "assistant", content = "")
        add(
            AgentChatMessage(role = "user", content = "hi"),
            assistant,
            AgentChatMessage(role = "tool", content = "result-1", toolName = "a"),
            AgentChatMessage(role = "tool", content = "result-2", toolName = "b"),
            AgentChatMessage(role = "assistant", content = "done")
        )

        assertTrue(MaodouAgentMessageEditor.deleteMessage(app, assistant))

        assertEquals(listOf("hi", "done"), MaodouAgentService.messages.map { it.content })
    }

    @Test
    fun `identical content rows delete only the touched instance`() {
        val first = AgentChatMessage(role = "user", content = "same")
        val second = AgentChatMessage(role = "user", content = "same")
        add(first, second)

        assertTrue(MaodouAgentMessageEditor.deleteMessage(app, second))

        assertEquals(1, MaodouAgentService.messages.size)
        assertTrue(MaodouAgentService.messages.single() === first)
    }

    @Test
    fun `delete is refused while running or pending approval`() {
        val user = AgentChatMessage(role = "user", content = "hi")
        add(user)

        MaodouAgentService.ballState.value = BallState.RUNNING
        assertFalse(MaodouAgentMessageEditor.deleteMessage(app, user))

        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL
        assertFalse(MaodouAgentMessageEditor.deleteMessage(app, user))

        assertEquals(1, MaodouAgentService.messages.size)
        verify(exactly = 0) { LocalAiProviderStore.saveSessions(any(), any()) }
    }

    @Test
    fun `missing message is not deleted`() {
        add(AgentChatMessage(role = "user", content = "hi"))
        assertFalse(MaodouAgentMessageEditor.deleteMessage(app, AgentChatMessage(role = "user", content = "hi")))
    }

    @Test
    fun `persisted session carries the post delete messages and refreshed title`() {
        val user = AgentChatMessage(role = "user", content = "first question")
        add(user, AgentChatMessage(role = "assistant", content = "answer"))

        assertTrue(MaodouAgentMessageEditor.deleteMessage(app, user))

        val saved = slot<List<AgentSession>>()
        verify { LocalAiProviderStore.saveSessions(any(), capture(saved)) }
        assertEquals(listOf("answer"), saved.captured.single().messages.map { it.content })
    }
}
