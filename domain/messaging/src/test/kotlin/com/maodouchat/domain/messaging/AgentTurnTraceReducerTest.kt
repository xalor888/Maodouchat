package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentTurnTraceReducerTest {
    private val reducer = AgentTurnTraceReducer(newTurnGapMs = 180_000)
    private val empty = AgentTurnTraceState()

    @Test
    fun `tool rounds stay in one turn and a text answer closes it`() {
        val first = reducer.beginRound(empty, 1_000, "m", 3, 5, "{}")
        assertEquals(1, first.roundIndex)
        assertTrue(first.state.active)
        assertEquals(1, first.state.turnId)
        assertEquals(1, first.state.rounds.size)
        assertEquals("pending", first.state.rounds.single().outcome)

        val afterTools = reducer.finishRound(first.state, 1_100, 1, "tools", "call a", 100)
        assertTrue(afterTools.active)
        assertEquals("tools", afterTools.rounds.single().outcome)

        val second = reducer.beginRound(afterTools, 1_200, "m", 4, 5, "{}")
        assertEquals(2, second.roundIndex)
        assertEquals(1, second.state.turnId)
        assertEquals(2, second.state.rounds.size)

        val afterText = reducer.finishRound(second.state, 1_500, 2, "text", "hello", 300)
        assertFalse(afterText.active)
        assertEquals("text", afterText.rounds.last().outcome)

        val next = reducer.beginRound(afterText, 1_600, "m", 2, 5, "{}")
        assertEquals(2, next.state.turnId)
        assertEquals(1, next.state.rounds.size)
        assertTrue(next.state.tools.isEmpty())
    }

    @Test
    fun `idle gap starts a new turn even if the previous one never closed`() {
        val first = reducer.beginRound(empty, 10_000, "m", 1, 5, "{}")
        val stuck = reducer.finishRound(first.state, 10_100, 1, "tools", "call", 100)
        val next = reducer.beginRound(stuck, 10_100 + 180_001, "m", 1, 5, "{}")
        assertEquals(2, next.state.turnId)
        assertEquals(1, next.state.rounds.size)
    }

    @Test
    fun `begin keeps a pending round so the UI can show the in-flight request`() {
        val round = reducer.beginRound(empty, 5_000, "gpt", 7, 9, "{\"model\":\"gpt\"}")
        val pending = round.state.rounds.single()
        assertEquals("gpt", pending.model)
        assertEquals(7, pending.messageCount)
        assertEquals(9, pending.toolCount)
        assertEquals("{\"model\":\"gpt\"}", pending.requestBody)
        assertEquals(0, pending.durationMs)
    }

    @Test
    fun `tools record duration result size and a capped preview`() {
        val state = reducer.addTool(
            empty,
            8_000,
            AgentTraceTool(
                name = "list_chats",
                args = "{}",
                durationMs = 42,
                resultChars = 12_000,
                resultPreview = "x".repeat(2_000),
            )
        )
        assertEquals(1, state.tools.size)
        assertEquals(42, state.tools.single().durationMs)
        assertEquals(12_000, state.tools.single().resultChars)
        assertEquals(2_000, state.tools.single().resultPreview.length)
        assertEquals(8_000, state.lastEventAt)
    }

    @Test
    fun `an automatic retry stays in the same turn`() {
        val first = reducer.beginRound(empty, 1_000, "m", 3, 5, "{}")
        val failed = reducer.finishRound(first.state, 1_300, 1, "error", "上游 500", 300)
        assertFalse(failed.active)

        // 800ms 退避后的重试请求：应与失败请求同属一轮。
        val second = reducer.beginRound(failed, 2_100, "m", 3, 5, "{}")
        assertEquals(1, second.state.turnId)
        assertEquals(2, second.state.rounds.size)
        assertEquals(2, second.roundIndex)
        assertEquals("error", second.state.rounds.first().outcome)
    }

    @Test
    fun `a manual retry later than the retry window starts a new turn`() {
        val first = reducer.beginRound(empty, 1_000, "m", 3, 5, "{}")
        val failed = reducer.finishRound(first.state, 1_300, 1, "error", "上游 500", 300)
        val manual = reducer.beginRound(failed, 1_300 + 3_001, "m", 3, 5, "{}")
        assertEquals(2, manual.state.turnId)
        assertEquals(1, manual.state.rounds.size)
    }

    @Test
    fun `elapsed freezes once the turn is closed`() {
        val started = reducer.beginRound(empty, 20_000, "m", 1, 5, "{}").state
        val finished = reducer.finishRound(started, 23_000, 1, "text", "hi", 3_000)
        assertEquals(3_000, finished.elapsedMs(120_000))
    }

    @Test
    fun `switching accounts clears the previous account's trace`() {
        val owned = reducer.beginRound(empty, 1_000, "m", 3, 5, "{}").state.copy(ownerId = "u1")
        val withTool = reducer.addTool(
            owned,
            1_100,
            AgentTraceTool("list_chats", "{}", 5, 10, "u1 的会话"),
        )
        val switched = reducer.ensureOwner(withTool, "u2")
        assertEquals("u2", switched.ownerId)
        assertTrue(switched.rounds.isEmpty())
        assertTrue(switched.tools.isEmpty())

        val same = reducer.ensureOwner(withTool, "u1")
        assertEquals(withTool, same)
    }

    @Test
    fun `elapsed is measured from the turn start`() {
        val started = reducer.beginRound(empty, 20_000, "m", 1, 5, "{}").state
        assertEquals(1_500, started.elapsedMs(21_500))
        assertEquals(0, AgentTurnTraceState().elapsedMs(99_999))
    }
}
