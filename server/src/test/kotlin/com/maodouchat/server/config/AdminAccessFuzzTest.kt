package com.maodouchat.server.config

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// oracle：动态管理员集合的集合语义。静态集合（MASTER_ADMINS 环境变量，
// CI 单测里为空）只当常数偏移：期望总数 = 测试开始时的总数 + 我方集合大小。
internal class AdminAccessOracle242(private val baseTotal: Int) {
    val mine = mutableSetOf<String>()
    fun expectedTotal(): Int = baseTotal + mine.size
    fun isAdmin(id: String): Boolean = id in mine
}

class AdminAccessFuzzTest {

    private fun freshPrefix242(r: Random): String = "fuzz242-" + r.nextLong().toString(36) + "-"

    @Test
    fun `random grant revoke sequence matches set oracle`() {
        val r = Random(24221)
        val prefix = freshPrefix242(r)
        val pool = (0 until 8).map { prefix + "u" + it }
        val base = AdminAccess.totalAdmins()
        val oracle = AdminAccessOracle242(base)
        val granted = mutableSetOf<String>()
        try {
            repeat(200) {
                val id = pool[r.nextInt(pool.size)]
                when (r.nextInt(4)) {
                    0 -> {
                        AdminAccess.grantAdmin(id)
                        oracle.mine.add(id)
                        granted.add(id)
                    }
                    1 -> {
                        AdminAccess.revokeAdmin(id)
                        oracle.mine.remove(id)
                        granted.remove(id)
                    }
                    2 -> assertEquals(oracle.isAdmin(id), AdminAccess.isAdmin(id))
                    else -> assertEquals(oracle.expectedTotal(), AdminAccess.totalAdmins())
                }
                assertEquals(oracle.expectedTotal(), AdminAccess.totalAdmins())
            }
        } finally {
            granted.forEach { AdminAccess.revokeAdmin(it) }
        }
        assertEquals(base, AdminAccess.totalAdmins())
    }

    @Test
    fun `grant is idempotent`() {
        val r = Random(24222)
        val id = freshPrefix242(r) + "once"
        val base = AdminAccess.totalAdmins()
        assertFalse(AdminAccess.isAdmin(id))
        try {
            AdminAccess.grantAdmin(id)
            assertTrue(AdminAccess.isAdmin(id))
            assertEquals(base + 1, AdminAccess.totalAdmins())
            AdminAccess.grantAdmin(id)
            assertTrue(AdminAccess.isAdmin(id))
            assertEquals(base + 1, AdminAccess.totalAdmins())
            AdminAccess.revokeAdmin(id)
            assertFalse(AdminAccess.isAdmin(id))
            assertEquals(base, AdminAccess.totalAdmins())
            AdminAccess.revokeAdmin(id)
            assertFalse(AdminAccess.isAdmin(id))
            assertEquals(base, AdminAccess.totalAdmins())
        } finally {
            AdminAccess.revokeAdmin(id)
        }
    }

    @Test
    fun `unknown ids are not admin`() {
        val r = Random(24223)
        val prefix = freshPrefix242(r)
        repeat(100) {
            assertFalse(AdminAccess.isAdmin(prefix + "never-" + r.nextInt(1_000_000)))
        }
    }

    @Test
    fun `revoke of unknown id is a no-op`() {
        val r = Random(24224)
        val prefix = freshPrefix242(r)
        val base = AdminAccess.totalAdmins()
        repeat(50) {
            val id = prefix + "ghost-" + r.nextInt(1_000_000)
            AdminAccess.revokeAdmin(id)
            assertFalse(AdminAccess.isAdmin(id))
            assertEquals(base, AdminAccess.totalAdmins())
        }
    }
}
