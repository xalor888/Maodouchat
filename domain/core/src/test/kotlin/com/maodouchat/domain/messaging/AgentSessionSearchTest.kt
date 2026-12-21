package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentSessionSearchTest {

    private fun session(id: String, title: String, vararg messages: String) = AgentSession(
        id = id,
        title = title,
        createdAt = 1L,
        messages = messages.map { AgentChatMessage(role = "user", content = it) }
    )

    @Test
    fun `matches session title`() {
        val sessions = listOf(
            session("s1", "周末旅行计划"),
            session("s2", "工作周报")
        )
        assertEquals(listOf("s1"), AgentSessionSearch.filter(sessions, "旅行").map { it.id })
        assertEquals(listOf("s2"), AgentSessionSearch.filter(sessions, "周报").map { it.id })
    }

    @Test
    fun `matches message content not only title`() {
        val sessions = listOf(
            session("s1", "新对话", "帮我给猫起个名字"),
            session("s2", "新对话", "写一封请假邮件")
        )
        assertEquals(listOf("s1"), AgentSessionSearch.filter(sessions, "名字").map { it.id })
        assertEquals(listOf("s2"), AgentSessionSearch.filter(sessions, "请假").map { it.id })
    }

    @Test
    fun `requires every query token to match`() {
        val sessions = listOf(
            session("s1", "旅行", "去杭州的行程"),
            session("s2", "旅行", "去北京看雪")
        )
        assertEquals(listOf("s1"), AgentSessionSearch.filter(sessions, "旅行 杭州").map { it.id })
        assertTrue(AgentSessionSearch.filter(sessions, "旅行 广州").isEmpty())
    }

    @Test
    fun `blank query keeps every session`() {
        val sessions = listOf(session("s1", "a", "x"), session("s2", "b", "y"))
        assertEquals(sessions, AgentSessionSearch.filter(sessions, ""))
        assertEquals(sessions, AgentSessionSearch.filter(sessions, "   "))
    }

    @Test
    fun `latin query is case insensitive`() {
        val sessions = listOf(session("s1", "Kotlin Coroutines"))
        assertEquals(listOf("s1"), AgentSessionSearch.filter(sessions, "coroutines").map { it.id })
    }

    @Test
    fun `long sessions are indexed per message so tail content stays searchable`() {
        val filler = "f".repeat(4000)
        val sessions = listOf(session("s1", "长会话", filler, "最后一句话是暗号"))
        assertEquals(listOf("s1"), AgentSessionSearch.filter(sessions, "暗号").map { it.id })
        assertFalse(AgentSessionSearch.filter(sessions, "不存在的词").isNotEmpty())
    }

    @Test
    fun `preview skips system and tool rows and truncates`() {
        val sessions = listOf(
            AgentSession(
                id = "s1",
                title = "t",
                createdAt = 1L,
                messages = listOf(
                    AgentChatMessage(role = "system", content = "hidden"),
                    AgentChatMessage(role = "tool", content = "tool output"),
                    AgentChatMessage(role = "user", content = "y".repeat(100))
                )
            )
        )
        val preview = AgentSessionSearch.preview(sessions.single())
        assertEquals("y".repeat(AgentSessionSearch.PREVIEW_CHARS), preview)
    }

    @Test
    fun `sessions sort by most recent activity`() {
        val old = AgentSession(id = "old", title = "老", createdAt = 1L, updatedAt = 10L, messages = emptyList())
        val fresh = AgentSession(id = "fresh", title = "新", createdAt = 2L, updatedAt = 99L, messages = emptyList())
        assertEquals(listOf("fresh", "old"), AgentSessionSearch.sortedByRecent(listOf(old, fresh)).map { it.id })
    }
}
