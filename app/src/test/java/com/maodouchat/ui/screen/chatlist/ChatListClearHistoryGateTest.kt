package com.maodouchat.ui.screen.chatlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListClearHistoryGateTest {

    @Test
    fun `locked chat clear history is blocked before sensitive gate`() {
        var gateCalls = 0
        var cleared: String? = null
        var rejected = false
        val gate = ChatListClearHistoryGate(
            confirmSensitive = { _, _ -> gateCalls++ },
            clearHistory = { cleared = it },
        )

        val requested = gate.request(
            chatId = "locked-chat",
            isSecret = false,
            isLocked = true,
            onRejected = { rejected = true },
        )

        assertFalse(requested)
        assertEquals("未解锁会话不得进入敏感动作认证", 0, gateCalls)
        assertNull("未解锁会话不得执行清空历史", cleared)
        assertTrue(rejected)
    }

    @Test
    fun `secret chat clear history is blocked before sensitive gate`() {
        var gateCalls = 0
        var cleared: String? = null
        val gate = ChatListClearHistoryGate(
            confirmSensitive = { _, _ -> gateCalls++ },
            clearHistory = { cleared = it },
        )

        val requested = gate.request(chatId = "secret-chat", isSecret = true, isLocked = false)

        assertFalse(requested)
        assertEquals(0, gateCalls)
        assertNull(cleared)
    }

    @Test
    fun `normal chat clears only after sensitive gate succeeds`() {
        var pendingSuccess: (() -> Unit)? = null
        var pendingFailure: ((String?) -> Unit)? = null
        var cleared: String? = null
        val gate = ChatListClearHistoryGate(
            confirmSensitive = { success, failure ->
                pendingSuccess = success
                pendingFailure = failure
            },
            clearHistory = { cleared = it },
        )

        assertTrue(gate.request(chatId = "normal-chat", isSecret = false, isLocked = false))
        assertNull("认证成功前不得执行清空历史", cleared)

        pendingFailure?.invoke("canceled")
        assertNull("认证失败不得执行清空历史", cleared)

        pendingSuccess?.invoke()
        assertEquals("normal-chat", cleared)
    }
}
