package com.maodouchat.domain.conversation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListMenuPolicyTest {

    @Test
    fun `secret chat hides identity and clear history actions`() {
        val visibility = ChatListMenuPolicy.visibility(isSecret = true, isLocked = false)

        assertFalse("密聊禁止复制真实名称", visibility.canCopyName)
        assertFalse("密聊禁止查看真实资料", visibility.canViewProfile)
        assertFalse("密聊禁止从列表直接清空历史", visibility.canClearHistory)
    }

    @Test
    fun `locked chat hides identity and clear history actions`() {
        val visibility = ChatListMenuPolicy.visibility(isSecret = false, isLocked = true)

        assertFalse("PIN 锁定会话禁止复制真实名称", visibility.canCopyName)
        assertFalse("PIN 锁定会话禁止查看真实资料", visibility.canViewProfile)
        assertFalse("未解锁会话禁止直接清空历史", visibility.canClearHistory)
    }

    @Test
    fun `normal chat keeps the three actions`() {
        val visibility = ChatListMenuPolicy.visibility(isSecret = false, isLocked = false)

        assertTrue(visibility.canCopyName)
        assertTrue(visibility.canViewProfile)
        assertTrue(visibility.canClearHistory)
    }
}
