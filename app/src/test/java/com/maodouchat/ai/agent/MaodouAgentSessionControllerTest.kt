package com.maodouchat.ai.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentSessionControllerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun session(id: String, updatedAt: Long) = AgentSession(
        id = id,
        title = "title-$id",
        createdAt = 1L,
        updatedAt = updatedAt,
        messages = listOf(AgentChatMessage(role = "user", content = id))
    )

    @Before
    fun setUp() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.saveSessions(any(), any()) } returns Unit
        every { LocalAiProviderStore.deleteSession(any(), any()) } returns true
        every { LocalAiProviderStore.renameSession(any(), any(), any()) } returns true
    }

    @After
    fun tearDown() {
        unmockkObject(LocalAiProviderStore)
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.currentSessionId.value = null
        MaodouAgentService.ballState.value = BallState.IDLE
    }

    @Test
    fun `new session appends and switches`() {
        MaodouAgentSessionController.newSession(app)
        assertEquals(1, MaodouAgentService.sessions.size)
        assertEquals(MaodouAgentService.sessions.single().id, MaodouAgentService.currentSessionId.value)
    }

    @Test
    fun `switch rejects unknown id and busy state`() {
        MaodouAgentService.sessions.add(session("a", 1))
        assertFalse(MaodouAgentSessionController.switchSession(app, "missing"))
        assertNull(MaodouAgentService.currentSessionId.value)

        MaodouAgentService.ballState.value = BallState.RUNNING
        assertFalse(MaodouAgentSessionController.switchSession(app, "a"))
        assertNull(MaodouAgentService.currentSessionId.value)
    }

    @Test
    fun `deleting a non current session keeps the current one`() {
        MaodouAgentService.sessions.addAll(listOf(session("a", 10), session("b", 20)))
        MaodouAgentService.switchSession(app, "b")

        assertTrue(MaodouAgentSessionController.deleteSession(app, "a"))

        assertEquals(listOf("b"), MaodouAgentService.sessions.map { it.id })
        assertEquals("b", MaodouAgentService.currentSessionId.value)
    }

    @Test
    fun `deleting the current session switches to the most recent survivor`() {
        MaodouAgentService.sessions.addAll(listOf(session("a", 10), session("b", 20), session("c", 30)))
        MaodouAgentService.switchSession(app, "c")

        assertTrue(MaodouAgentSessionController.deleteSession(app, "c"))

        assertEquals("b", MaodouAgentService.currentSessionId.value)
        assertEquals(listOf("b"), MaodouAgentService.messages.map { it.content })
    }

    @Test
    fun `deleting the last session creates a fresh one`() {
        MaodouAgentService.sessions.add(session("only", 10))
        MaodouAgentService.switchSession(app, "only")

        assertTrue(MaodouAgentSessionController.deleteSession(app, "only"))

        assertEquals(1, MaodouAgentService.sessions.size)
        assertTrue(MaodouAgentService.sessions.single().id != "only")
        assertEquals(MaodouAgentService.sessions.single().id, MaodouAgentService.currentSessionId.value)
    }

    @Test
    fun `delete is refused while a turn is running`() {
        MaodouAgentService.sessions.add(session("a", 10))
        MaodouAgentService.ballState.value = BallState.PENDING_APPROVAL

        assertFalse(MaodouAgentSessionController.deleteSession(app, "a"))
        assertEquals(1, MaodouAgentService.sessions.size)
        verify(exactly = 0) { LocalAiProviderStore.deleteSession(any(), any()) }
    }

    @Test
    fun `rename trims and truncates and updates the in memory session`() {
        MaodouAgentService.sessions.add(session("a", 10))
        val long = "  " + "x".repeat(60) + "  "

        val renamed = MaodouAgentSessionController.renameSession(app, "a", long)

        assertEquals("x".repeat(40), renamed)
        assertEquals("x".repeat(40), MaodouAgentService.sessions.single().title)
    }

    @Test
    fun `rename rejects blank titles and unknown ids`() {
        MaodouAgentService.sessions.add(session("a", 10))
        assertNull(MaodouAgentSessionController.renameSession(app, "a", "   "))
        assertNull(MaodouAgentSessionController.renameSession(app, "missing", "name"))
        assertEquals("title-a", MaodouAgentService.sessions.single().title)
    }

    @Test
    fun `rename does not change storage when the local layer refuses`() {
        MaodouAgentService.sessions.add(session("a", 10))
        every { LocalAiProviderStore.renameSession(any(), any(), any()) } returns false

        assertNull(MaodouAgentSessionController.renameSession(app, "a", "new"))
        assertEquals("title-a", MaodouAgentService.sessions.single().title)
    }
}
