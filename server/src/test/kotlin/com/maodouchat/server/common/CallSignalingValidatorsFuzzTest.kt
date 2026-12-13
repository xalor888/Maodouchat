package com.maodouchat.server.common

import com.maodouchat.server.repository.ConversationQueryRepository
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 通话信令群元数据校验：只覆盖进 DB 之前的前置判定（查库分支需真实 DB，
// 本地 kotlinc 与 CI 均无库可查，故不在此断言；探针用桩覆盖 chat 为空分支）。
class CallSignalingValidatorsFuzzTest {

    private val repo = ConversationQueryRepository()

    private fun check(
        groupId: String,
        members: List<String>,
        invite: Boolean = false,
        callId: String = "c1",
        from: String = "u1",
        to: String = "u2",
    ) = runBlocking { CallSignalingValidators.isValidGroupSignalMetadata(
        groupId = groupId,
        groupMemberIds = members,
        groupInvite = invite,
        callId = callId,
        fromUserId = from,
        toUserId = to,
        conversationQueryRepository = repo,
    ) }

    @Test
    fun `blank group id rules`() {
        assertTrue(check("", emptyList()))
        assertTrue(check("   ", emptyList()))
        assertFalse(check("", listOf("u1")))
        assertFalse(check("", emptyList(), invite = true))
        assertFalse(check("  ", listOf("u1", "u2")))
    }

    @Test
    fun `blank call id and bad group id`() {
        val members = listOf("u1", "u2")
        assertFalse(check("g1", members, callId = ""))
        assertFalse(check("g1", members, callId = "   "))
        assertFalse(check("g!", members))
        assertFalse(check("g 1", members))
        assertFalse(check("g.1", members))
        assertFalse(check("g/1", members))
        assertFalse(check("g@1", members))
        assertFalse(check("g".repeat(101), members))
        // callId 内容本身不做格式校验：非法 callId 在成员数合规前不会提前返回，
        // 这里用成员数 1 挡在查库前，只确认前置判定仍按成员数拒绝。
        assertFalse(check("g1", listOf("u1"), callId = "!!!"))
    }

    @Test
    fun `member set rules`() {
        assertFalse(check("g1", emptyList()))
        assertFalse(check("g1", listOf("u1")))
        assertFalse(check("g1", listOf("u1", "u2", "u3", "u4", "u5", "u6", "u7")))
        assertFalse(check("g1", listOf("u1", "u1")))
        assertFalse(check("g1", listOf("u1", "u2"), from = "u3"))
        assertFalse(check("g1", listOf("u1", "u2"), to = "u3"))
    }

    @Test
    fun `group id regex boundaries`() {
        val members = listOf("u1", "u2")
        assertFalse(check("g".repeat(101), members))
        assertFalse(check("a.b_c", members))
        assertFalse(check("g#1", members))
        assertFalse(check("g\t1", members))
        assertFalse(check("g\n1", members))
    }
}
