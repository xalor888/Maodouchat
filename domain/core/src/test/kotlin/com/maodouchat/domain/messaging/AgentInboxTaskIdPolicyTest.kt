package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 收件箱建待办的确定性主键：同一 key 永远同一 id，不同 key 不同 id，
 * 空 key 不建（与 `buildTask` 的早退一致），超长 key 不截断。
 */
class AgentInboxTaskIdPolicyTest {

    private val commitmentKey = "commitment|c1|明天下午3点前发我|明天下午3点"
    private val questionKey = "question|c1|预算表你确认了吗|"

    @Test
    fun `same key yields the same id across calls`() {
        val first = AgentInboxTaskIdPolicy.taskId(commitmentKey)
        val second = AgentInboxTaskIdPolicy.taskId(commitmentKey)

        assertEquals(first, second)
        // 钉住已知向量（hashlib 侧算好的值），防止哪天换哈希/换长度悄悄改了 id。
        assertEquals("ai_task_ea3f32edf051ed26", first)
    }

    @Test
    fun `different keys yield different ids`() {
        val a = AgentInboxTaskIdPolicy.taskId(commitmentKey)
        val b = AgentInboxTaskIdPolicy.taskId(questionKey)

        assertNotEquals(a, b)
        assertEquals("ai_task_86910387b6ef0210", b)
    }

    @Test
    fun `key kinds never collide even when text and due text are identical`() {
        val asQuestion = AgentInboxTaskIdPolicy.taskId("question|c1|周五前给答复|周五前")
        val asCommitment = AgentInboxTaskIdPolicy.taskId("commitment|c1|周五前给答复|周五前")

        assertNotEquals(asQuestion, asCommitment)
    }

    @Test
    fun `blank keys have no id`() {
        assertNull(AgentInboxTaskIdPolicy.taskId(""))
        assertNull(AgentInboxTaskIdPolicy.taskId("   "))
        assertNull(AgentInboxTaskIdPolicy.taskId("\n\t"))
    }

    @Test
    fun `very long keys are hashed whole rather than truncated`() {
        val prefix = "commitment|c1|" + "很长的正文".repeat(2000)
        val a = AgentInboxTaskIdPolicy.taskId(prefix + "|A")
        val b = AgentInboxTaskIdPolicy.taskId(prefix + "|B")

        assertNotEquals(a, b)
        assertEquals(AgentInboxTaskIdPolicy.ID_PREFIX.length + 16, a!!.length)
        assertTrue(a.startsWith(AgentInboxTaskIdPolicy.ID_PREFIX))
    }

    @Test
    fun `id is always the prefix plus lowercase hex`() {
        val id = AgentInboxTaskIdPolicy.taskId("mention|c9|记得看周报|")

        assertTrue(Regex("^ai_task_[0-9a-f]{16}$").matches(id!!), id)
    }
}
