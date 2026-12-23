package com.maodouchat.server

import com.maodouchat.server.db.DbActivityPubReplayGuard
import com.maodouchat.server.db.FederationReplayKeys
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 重放票据的**跨实例**行为（B1 第二十五片，真 PG）。
 *
 * 内存实现已被单测覆盖；这里验证只有落库才成立的三件事：
 * 1. 同一票据第二次被拒（主键唯一性）；
 * 2. TTL 过期后同一票据可再次通过（且过期行被顺带清理）；
 * 3. 换一个 guard 实例（模拟另一个节点）仍能看到同一张票据 —— 这正是"跨实例"的定义。
 */
@Tag("postgres")
class PostgresActivityPubReplayGuardTest {

    private fun newScopedDatabase() {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        val schema = "maodou_rg_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        DriverManager.getConnection(baseUrl).use { c ->
            c.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        transaction { SchemaUtils.create(FederationReplayKeys) }
    }

    @Test
    fun `duplicate ticket is rejected and a second instance sees it too`() {
        newScopedDatabase()
        val nodeA = DbActivityPubReplayGuard(clock = { 1_000L })
        val nodeB = DbActivityPubReplayGuard(clock = { 1_000L })

        assertTrue(nodeA.accept("kid|sig-1"))
        assertFalse(nodeA.accept("kid|sig-1"), "同一节点重复必须拒绝")
        assertFalse(nodeB.accept("kid|sig-1"), "另一节点也必须看到这张票据（否则重放防护减半）")
        assertEquals(1, nodeA.size())
    }

    @Test
    fun `expired ticket is accepted again and purged`() {
        newScopedDatabase()
        var now = 0L
        val guard = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { now })

        assertTrue(guard.accept("k1"))
        now = 500L
        assertFalse(guard.accept("k1"))
        now = 1_500L
        assertTrue(guard.accept("k1"), "超过 TTL 应视为新请求")
        assertEquals(1, guard.size(), "过期行应被顺带清理，不应累积")
    }

    @Test
    fun `blank ticket never passes`() {
        newScopedDatabase()
        val guard = DbActivityPubReplayGuard(clock = { 0L })
        assertFalse(guard.accept(""))
        assertFalse(guard.accept("   "))
        assertEquals(0, guard.size())
    }
}
