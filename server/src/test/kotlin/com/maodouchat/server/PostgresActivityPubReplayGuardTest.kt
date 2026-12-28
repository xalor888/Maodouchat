package com.maodouchat.server

import com.maodouchat.server.db.DbActivityPubReplayGuard
import com.maodouchat.server.db.FederationReplayKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    fun `duplicate ticket is rejected and a second instance sees it too`() = runBlocking {
        newScopedDatabase()
        val nodeA = DbActivityPubReplayGuard(clock = { 1_000L })
        val nodeB = DbActivityPubReplayGuard(clock = { 1_000L })

        assertTrue(nodeA.accept("kid|sig-1"))
        assertFalse(nodeA.accept("kid|sig-1"), "同一节点重复必须拒绝")
        assertFalse(nodeB.accept("kid|sig-1"), "另一节点也必须看到这张票据（否则重放防护减半）")
        assertEquals(1, nodeA.size())
    }

    @Test
    fun `expired ticket is accepted again and purged`() = runBlocking {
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
    fun `blank ticket never passes`() = runBlocking {
        newScopedDatabase()
        val guard = DbActivityPubReplayGuard(clock = { 0L })
        assertFalse(guard.accept(""))
        assertFalse(guard.accept("   "))
        assertEquals(0, guard.size())
    }

    @Test
    fun `overlong ticket is truncated consistently and rejected on replay`() = runBlocking {
        newScopedDatabase()
        val guard = DbActivityPubReplayGuard(clock = { 1_000L })
        val longKey = "a".repeat(200)

        assertTrue(guard.accept(longKey))
        assertFalse(guard.accept(longKey))
        assertFalse(guard.accept("a".repeat(128)))
        assertEquals(1, guard.size())
    }

    @Test
    fun `concurrent accept across instances lets exactly one winner pass`() = runBlocking {
        newScopedDatabase()
        val concurrency = 16
        val ready = CountDownLatch(concurrency)
        val start = CountDownLatch(1)
        val results = (0 until concurrency).map {
            val node = DbActivityPubReplayGuard(clock = { 5_000L })
            async(Dispatchers.IO) {
                ready.countDown()
                assertTrue(start.await(10, TimeUnit.SECONDS))
                node.accept("kid|concurrent-sig")
            }
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        start.countDown()
        val winners = results.awaitAll().count { it }
        assertEquals(1, winners, "并发重放票据必须全局仅放行一次")
        assertEquals(1, DbActivityPubReplayGuard(clock = { 5_000L }).size())
    }

    @Test
    fun `concurrent accept on expired ticket lets exactly one winner pass`() = runBlocking {
        newScopedDatabase()
        val seed = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { 0L })
        assertTrue(seed.accept("kid|expiring"))

        val concurrency = 12
        val ready = CountDownLatch(concurrency)
        val start = CountDownLatch(1)
        val results = (0 until concurrency).map {
            val node = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { 1_500L })
            async(Dispatchers.IO) {
                ready.countDown()
                assertTrue(start.await(10, TimeUnit.SECONDS))
                node.accept("kid|expiring")
            }
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        start.countDown()
        val winners = results.awaitAll().count { it }
        assertEquals(1, winners, "过期票据并发重建仍应仅放行一次")
        assertEquals(1, seed.size())
    }
}
