package com.maodouchat.server.db

import com.maodouchat.server.plugins.ActivityPubDeliveryPolicy
import com.maodouchat.server.plugins.ActivityPubDeliveryWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityPubPersistenceBehaviorTest {

    private val inbox = "https://b.test/ap/channels/x/inbox"

    private fun connectH2(postgresMode: Boolean): Database {
        val modePart = if (postgresMode) ";MODE=PostgreSQL" else ""
        val db = Database.connect(
            url = "jdbc:h2:mem:ap-persist-${UUID.randomUUID()}$modePart;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
        )
        TransactionManager.defaultDatabase = db
        transaction(db) {
            SchemaUtils.create(FederationDeliveryQueue, FederationReplayKeys)
        }
        return db
    }

    @Test
    fun `delivery queue supports idempotent upsert retry backoff give up and limit guard on both H2 modes`() = runBlocking {
        listOf(false, true).forEach { postgresMode ->
            val db = connectH2(postgresMode)
            var now = 1_000L
            val queue = DbActivityPubDeliveryQueue(clock = { now })

            val initial = queue.enqueue(inbox, "a-1", """{"v":1}""", nowMs = 1_000L)
            assertEquals(0, initial.attempts)
            assertEquals(1_000L, initial.nextAttemptAtMs)
            assertTrue(queue.recordFailure(inbox, "a-1", nowMs = 1_000L))
            assertEquals(1, queue.due(1_000L + ActivityPubDeliveryPolicy.BASE_DELAY_MS).single().attempts)

            now = 9_999L
            queue.enqueue(inbox, "a-1", """{"v":2}""", nowMs = 2_000L)
            assertEquals(1, queue.size())
            val stored = transaction(db) {
                FederationDeliveryQueue.selectAll()
                    .where { (FederationDeliveryQueue.inboxUri eq inbox) and (FederationDeliveryQueue.activityId eq "a-1") }
                    .single()
            }
            assertEquals("""{"v":2}""", stored[FederationDeliveryQueue.payload])
            assertEquals(0, stored[FederationDeliveryQueue.attempts])
            assertEquals(2_000L, stored[FederationDeliveryQueue.nextAttemptAt])
            assertEquals(1_000L, stored[FederationDeliveryQueue.createdAt], "H2(postgresMode=$postgresMode) 重复入队不得覆盖 createdAt")

            assertTrue(queue.due(2_000L, limit = 0).isEmpty())
            assertTrue(queue.due(2_000L, limit = -1).isEmpty())
            assertEquals(1, queue.due(2_000L, limit = 10).size)
            assertFalse(queue.recordFailure(inbox, "missing", nowMs = 2_000L))
            queue.recordSuccess(inbox, "missing")

            var retryNow = 2_000L
            var retried = true
            var rounds = 0
            while (retried && rounds < 20) {
                retried = queue.recordFailure(inbox, "a-1", nowMs = retryNow)
                retryNow += ActivityPubDeliveryPolicy.MAX_DELAY_MS
                rounds++
            }
            assertFalse(retried)
            assertEquals(ActivityPubDeliveryPolicy.MAX_ATTEMPTS, rounds)
            assertEquals(0, queue.size())
        }
    }

    @Test
    fun `delivery queue worker and concurrent operations preserve attempts and uniqueness`() = runBlocking {
        connectH2(postgresMode = true)
        val concurrency = 8
        val ready = CountDownLatch(concurrency)
        val start = CountDownLatch(1)
        val enqueueJobs = (0 until concurrency).map { idx ->
            val instance = DbActivityPubDeliveryQueue(clock = { 100L + idx })
            async(Dispatchers.IO) {
                ready.countDown()
                assertTrue(start.await(10, TimeUnit.SECONDS))
                instance.enqueue(inbox, "concurrent-a", """{"v":$idx}""", nowMs = 0L)
            }
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        start.countDown()
        enqueueJobs.awaitAll()

        val queue = DbActivityPubDeliveryQueue(clock = { 0L })
        assertEquals(1, queue.size())

        val failCount = 4
        val failReady = CountDownLatch(failCount)
        val failStart = CountDownLatch(1)
        val failJobs = (0 until failCount).map {
            val instance = DbActivityPubDeliveryQueue()
            async(Dispatchers.IO) {
                failReady.countDown()
                assertTrue(failStart.await(10, TimeUnit.SECONDS))
                instance.recordFailure(inbox, "concurrent-a", nowMs = 500L)
            }
        }
        assertTrue(failReady.await(10, TimeUnit.SECONDS))
        failStart.countDown()
        assertTrue(failJobs.awaitAll().all { it })
        assertEquals(failCount, queue.due(Long.MAX_VALUE).single().attempts)

        val worker = ActivityPubDeliveryWorker(
            queue = queue,
            sender = { true },
            clock = { Long.MAX_VALUE },
            jitter = { 0.0 },
        )
        assertEquals(ActivityPubDeliveryWorker.Result(1, 1, 0, 0), worker.runOnce())
        assertEquals(0, queue.size())
    }

    @Test
    fun `replay guard works across H2 modes normalizes long keys and propagates DB errors`() = runBlocking {
        listOf(false, true).forEach { postgresMode ->
            val db = connectH2(postgresMode)
            var now = 0L
            val nodeA = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { now })
            val nodeB = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { now })

            assertFalse(nodeA.accept(""))
            assertFalse(nodeA.accept("   "))
            assertTrue(nodeA.accept("kid|sig-1"))
            assertFalse(nodeB.accept("kid|sig-1"))

            val longKey = "x".repeat(160)
            assertTrue(nodeA.accept(longKey))
            assertFalse(nodeB.accept(longKey))
            assertFalse(nodeB.accept("x".repeat(128)))
            assertEquals(2, nodeA.size())

            now = 1_000L
            assertFalse(nodeA.accept("kid|sig-1"), "seenAt == now - ttlMs 仍按 < 语义拒绝")
            now = 1_001L
            assertTrue(nodeB.accept("kid|sig-1"))
            assertEquals(1, nodeA.size())

            transaction(db) { SchemaUtils.drop(FederationReplayKeys) }
            assertFailsWith<Exception> {
                nodeA.accept("after-drop")
            }
        }
    }

    @Test
    fun `replay guard concurrent accept on H2 allows exactly one winner`() = runBlocking {
        connectH2(postgresMode = true)
        val concurrency = 8
        val ready = CountDownLatch(concurrency)
        val start = CountDownLatch(1)
        val results = (0 until concurrency).map {
            val node = DbActivityPubReplayGuard(ttlMs = 1_000L, clock = { 5_000L })
            async(Dispatchers.IO) {
                ready.countDown()
                assertTrue(start.await(10, TimeUnit.SECONDS))
                node.accept("kid|concurrent-h2")
            }
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS))
        start.countDown()
        assertEquals(1, results.awaitAll().count { it })
        assertEquals(1, DbActivityPubReplayGuard(clock = { 5_000L }).size())
    }

    @Test
    fun `queue and replay guard follow newly connected default database across serverTransaction calls`() = runBlocking {
        connectH2(postgresMode = false)
        val queue = DbActivityPubDeliveryQueue(clock = { 10L })
        val guard = DbActivityPubReplayGuard(clock = { 10L })
        queue.enqueue(inbox, "db1-item", "one", nowMs = 0L)
        assertTrue(guard.accept("db1-key"))
        assertEquals(1, queue.size())
        assertEquals(1, guard.size())

        connectH2(postgresMode = false)
        assertEquals(0, queue.size(), "切换数据库后不得读到线程钉住的旧库数据")
        assertEquals(0, guard.size(), "切换数据库后不得读到线程钉住的旧库票据")
        assertTrue(guard.accept("db1-key"))
        queue.enqueue(inbox, "db2-item", "two", nowMs = 0L)
        assertEquals(listOf("db2-item"), queue.due(0L).map { it.activityId })
    }
}
