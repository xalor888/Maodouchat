package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 重试目标必须绑定会话。
 *
 * 真 bug：`MaodouAgentService` 只记「最后一条用户消息」和「最后一个待审批调用」，
 * 不记会话。用户切到另一个会话后再点「重试」，上一轮的文本与工具调用会被塞进
 * 新会话——内容串台，副作用工具还可能在错误会话里被执行。
 */
class AgentRetryStateTest {

    private val call = AgentToolCall("c1", "send_text_message", """{"chatId":"a","text":"hi"}""")

    @Test
    fun `retry is allowed in the session that started the turn`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "发一句")
        state.recordApprovedCall(call)

        val target = state.current("s1")
        assertEquals("s1", target?.sessionId)
        assertEquals("发一句", target?.userText)
        assertEquals(call, target?.approvedCall)
    }

    @Test
    fun `switching session drops the retry target`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "发一句")
        state.recordApprovedCall(call)

        state.onSessionSwitched("s2")

        assertNull(state.current("s2"), "切会话后不能拿上一轮的内容重试")
        assertNull(state.current("s1"), "旧会话的目标也必须失效")
    }

    @Test
    fun `target from another session is never returned`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "发一句")
        assertNull(state.current("s2"))
        assertTrue(state.current("s1") != null)
    }

    @Test
    fun `new session clears the target`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "发一句")
        state.onNewSession("s3")
        assertNull(state.current("s3"))
        assertNull(state.current("s1"))
    }

    @Test
    fun `blank text never produces a retry target`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "   ")
        assertNull(state.current("s1"))
        assertFalse(AgentRetryState().hasTarget)
    }

    @Test
    fun `a new turn in the same session replaces the previous target`() {
        val state = AgentRetryState()
        state.beginTurn(sessionId = "s1", userText = "第一句")
        state.recordApprovedCall(call)
        state.beginTurn(sessionId = "s1", userText = "第二句")

        val target = state.current("s1")
        assertEquals("第二句", target?.userText)
        assertNull(target?.approvedCall, "新的一轮不能继承上一轮待审批的工具调用")
    }
}
