package com.maodouchat.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentSessionRowsTest {

    private fun session(id: String, messages: List<AgentChatMessage> = listOf(AgentChatMessage("user", "hi"))) =
        AgentSession(id = id, title = "auto-$id", createdAt = 100L, messages = messages)

    private fun stored(id: String, messagesJson: String, override: String = "", updatedAt: Long = 0L) =
        AgentSessionEntity(
            ownerUserId = "u1",
            id = id,
            title = "old-title",
            createdAt = 100L,
            messagesJson = messagesJson,
            sortOrder = 0,
            updatedAt = updatedAt,
            titleOverride = override
        )

    @Test
    fun `new session gets now as updatedAt`() {
        val rows = AgentSessionRows.build(emptyList(), listOf(session("s1")), "u1", now = 777L)
        assertEquals(777L, rows.single().updatedAt)
        assertEquals("", rows.single().titleOverride)
    }

    @Test
    fun `unchanged session keeps its stored updatedAt`() {
        val s = session("s1")
        val existing = stored("s1", com.maodouchat.data.local.entity.encodeAgentMessages(s.messages), updatedAt = 500L)
        val rows = AgentSessionRows.build(listOf(existing), listOf(s), "u1", now = 777L)
        assertEquals(500L, rows.single().updatedAt)
    }

    @Test
    fun `session with changed messages bumps updatedAt`() {
        val s = session("s1", listOf(AgentChatMessage("user", "new text")))
        val existing = stored("s1", com.maodouchat.data.local.entity.encodeAgentMessages(listOf(AgentChatMessage("user", "old text"))), updatedAt = 500L)
        val rows = AgentSessionRows.build(listOf(existing), listOf(s), "u1", now = 777L)
        assertEquals(777L, rows.single().updatedAt)
    }

    @Test
    fun `rename override survives a full rewrite`() {
        val s = session("s1")
        val existing = stored("s1", com.maodouchat.data.local.entity.encodeAgentMessages(s.messages), override = "我的标题", updatedAt = 500L)
        val rows = AgentSessionRows.build(listOf(existing), listOf(s), "u1", now = 777L)
        assertEquals("我的标题", rows.single().titleOverride)
    }

    @Test
    fun `deleted rows are not written back`() {
        val rows = AgentSessionRows.build(listOf(stored("gone", "[]")), listOf(session("kept")), "u1", now = 1L)
        assertEquals(listOf("kept"), rows.map { it.id })
        assertTrue(rows.all { it.ownerUserId == "u1" })
    }
}
