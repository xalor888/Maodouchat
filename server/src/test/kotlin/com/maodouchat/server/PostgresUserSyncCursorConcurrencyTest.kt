package com.maodouchat.server

import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.UserSyncPoints
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserSyncRepository
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 真实 PostgreSQL 下的 Phase 4 同步游标并发与保留窗口清理测试。
 *
 * 验证目标（H2 单测无法证明的部分）：
 * 1. **并发首次 ACK**：空表上 N 个线程同时 `advanceSyncPoint` → 唯一索引冲突（PG `23505`）
 *    被 [UserSyncRepository.advanceSyncPoint] 的重试吞掉，最终只有 1 行游标且值 = 最大 pts。
 * 2. **并发推进不回退**：已有游标时并发 ACK 混合更大/更小的 pts，最终值恒为历史最大值。
 * 3. **多设备隔离**：同一用户的 device 1 / device 2 游标互不影响。
 * 4. **保留窗口清理**：`purgeEventsOlderThan` 分批删除过期事件（batchSize < 待删数量，
 *    覆盖多批次循环），不删除窗口内事件，且**不动 `user_sync_points` 水位**。
 */
@Tag("postgres")
class PostgresUserSyncCursorConcurrencyTest {

    private fun <T> withPostgresSchema(block: () -> T): T {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?: "jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=maodouchat_test&password=maodouchat_test_password"
        val schema = "maodou_us_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_us_[a-f0-9]{12}$")))
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        return try {
            Database.connect(scopedUrl, driver = "org.postgresql.Driver")
            initDatabase()
            block()
        } finally {
            DriverManager.getConnection(baseUrl).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        }
    }

    @Test
    fun `concurrent first ack creates exactly one cursor row and keeps the max pts`() = withPostgresSchema {
        runBlocking {
            val repo = UserSyncRepository()
            val concurrency = 8
            val ready = CountDownLatch(concurrency)
            val start = CountDownLatch(1)
            val done = CountDownLatch(concurrency)
            val failures = ConcurrentHashMap.newKeySet<String>()
            val returned = ConcurrentHashMap.newKeySet<Long>()

            val threads = (1..concurrency).map { pts ->
                thread {
                    runBlocking {
                        ready.countDown()
                        start.await()
                        try {
                            returned.add(repo.advanceSyncPoint("u1", deviceId = 1, pts = pts.toLong()))
                        } catch (error: Throwable) {
                            failures.add("pts=$pts -> ${error::class.simpleName}: ${error.message}")
                        } finally {
                            done.countDown()
                        }
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "all threads ready")
            start.countDown()
            assertTrue(done.await(20, TimeUnit.SECONDS), "all threads done")
            threads.forEach { it.join() }

            assertTrue(failures.isEmpty(), "并发首次 ACK 不应抛出未捕获异常：$failures")
            val rows = transaction { UserSyncPoints.selectAll().where { UserSyncPoints.userId eq "u1" }.toList() }
            assertEquals(1, rows.size, "并发首次 ACK 只应产生 1 行游标，实际 ${rows.size}")
            assertEquals(concurrency.toLong(), rows.single()[UserSyncPoints.pts], "游标应等于最大 pts")
            assertEquals(concurrency.toLong(), repo.advanceSyncPoint("u1", deviceId = 1, pts = 1L), "小 pts 不得回退游标")
        }
    }

    @Test
    fun `concurrent acks never move the cursor backwards`() = withPostgresSchema {
        runBlocking {
            val repo = UserSyncRepository()
            assertEquals(100L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 100L), "种子游标")

            val concurrency = 12
            val ready = CountDownLatch(concurrency)
            val start = CountDownLatch(1)
            val done = CountDownLatch(concurrency)
            val observed = ConcurrentHashMap.newKeySet<Long>()
            val threads = (1..concurrency).map { index ->
                // 混合更小（1..50）与更大（101..112）的 pts，验证 max() 语义
                val pts = if (index % 2 == 0) index.toLong() else 100L + index
                thread {
                    runBlocking {
                        ready.countDown()
                        start.await()
                        try {
                            observed.add(repo.advanceSyncPoint("u1", deviceId = 1, pts = pts))
                        } finally {
                            done.countDown()
                        }
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "all threads ready")
            start.countDown()
            assertTrue(done.await(20, TimeUnit.SECONDS), "all threads done")
            threads.forEach { it.join() }

            val expected = (1..concurrency).maxOf { if (it % 2 == 0) it.toLong() else 100L + it }
            val finalPts = transaction {
                UserSyncPoints.selectAll()
                    .where { UserSyncPoints.userId eq "u1" }
                    .single()[UserSyncPoints.pts]
            }
            assertEquals(expected, finalPts, "并发 ACK 后游标应为历史最大值")
            assertTrue(observed.all { it <= expected }, "任何一次返回都不得超过最大值：$observed")
        }
    }

    @Test
    fun `device cursors are isolated per device`() = withPostgresSchema {
        runBlocking {
            val repo = UserSyncRepository()
            repo.advanceSyncPoint("u1", deviceId = 1, pts = 50L)
            repo.advanceSyncPoint("u1", deviceId = 2, pts = 10L)
            assertEquals(51L, repo.advanceSyncPoint("u1", deviceId = 1, pts = 51L))
            assertEquals(11L, repo.advanceSyncPoint("u1", deviceId = 2, pts = 11L), "device 2 不得被 device 1 推进")
            val rows = transaction { UserSyncPoints.selectAll().where { UserSyncPoints.userId eq "u1" }.toList() }
            assertEquals(2, rows.size, "两台设备应各有 1 行游标")
            val byDevice = rows.associate { it[UserSyncPoints.deviceId] to it[UserSyncPoints.pts] }
            assertEquals(mapOf(1 to 51L, 2 to 11L), byDevice, "两台设备游标必须独立推进")
        }
    }

    @Test
    fun `purge removes stale events in batches and keeps the sync watermark`() = withPostgresSchema {
        runBlocking {
            val repo = UserSyncRepository()
            val now = System.currentTimeMillis()
            val stale = 5
            repeat(stale) { index ->
                repo.recordEvent(
                    userId = "u1",
                    kind = UserEventKind.CONVERSATION,
                    conversationId = "c_purge",
                    payloadRef = "stale_$index",
                    nowMs = now - 10 * 24 * 60 * 60 * 1000L - index,
                )
            }
            val fresh = 2
            repeat(fresh) { index ->
                repo.recordEvent(
                    userId = "u1",
                    kind = UserEventKind.CONVERSATION,
                    conversationId = "c_purge",
                    payloadRef = "fresh_$index",
                    nowMs = now - index,
                )
            }
            val watermark = repo.advanceSyncPoint("u1", deviceId = 1, pts = (stale + fresh).toLong())

            val cutoff = now - 24 * 60 * 60 * 1000L
            val deleted = repo.purgeEventsOlderThan(cutoffMs = cutoff, batchSize = 2)

            assertEquals(stale, deleted, "应只删除窗口外的 $stale 条过期事件（分批 2 条/批）")
            val remaining = transaction {
                UserEvents.selectAll().where { UserEvents.userId eq "u1" }.map { it[UserEvents.payloadRef] }
            }
            assertEquals(fresh, remaining.size, "窗口内事件不得被清理，实际剩余 $remaining")
            assertTrue(remaining.all { it?.startsWith("fresh_") == true }, "剩余事件必须都是窗口内的：$remaining")
            val ptsAfter = repo.advanceSyncPoint("u1", deviceId = 1, pts = watermark)
            assertEquals(watermark, ptsAfter, "清理事件不得改动同步水位")
        }
    }

    @Test
    fun `purge rejects out-of-range batch size`() = withPostgresSchema {
        runBlocking {
            val repo = UserSyncRepository()
            val failed = runCatching { repo.purgeEventsOlderThan(cutoffMs = 0L, batchSize = 0) }.exceptionOrNull()
            assertTrue(failed is IllegalArgumentException, "batchSize=0 应被拒绝，实际 $failed")
            val tooBig = runCatching { repo.purgeEventsOlderThan(cutoffMs = 0L, batchSize = Int.MAX_VALUE) }
            assertTrue(tooBig.exceptionOrNull() is IllegalArgumentException, "超上限 batchSize 应被拒绝")
        }
    }
}
