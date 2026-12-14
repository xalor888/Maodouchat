package com.maodouchat.server.service

import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * B12：webhook outbox worker lease 的原子抢占、过期回收与终态保护。
 */
class BotWebhookOutboxTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:webhook-outbox-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `fresh pending row is claimable and second claim is rejected while leased`() = runBlocking {
        setupDb()
        val id = "wh_test_a"
        BotWebhookService.insertOutbox(id, "bot_1", "https://example.com/hook", "tok", """{"e":1}""", 1L)

        assertTrue(BotWebhookService.claimLease(id))
        // 活跃租约期内其他 worker 不得抢占
        assertFalse(BotWebhookService.claimLease(id))

        val row = transaction {
            BotWebhookOutbox.selectAll().where { BotWebhookOutbox.id eq id }.single()
        }
        assertNotNull(row[BotWebhookOutbox.leaseOwner])
        assertTrue(row[BotWebhookOutbox.leaseUntil] > System.currentTimeMillis())
        assertEquals("PENDING", row[BotWebhookOutbox.status])
    }

    @Test
    fun `expired lease is reclaimable after crash`() = runBlocking {
        setupDb()
        val id = "wh_test_b"
        BotWebhookService.insertOutbox(id, "bot_2", "https://example.com/hook", "tok", """{"e":2}""", 2L)
        assertTrue(BotWebhookService.claimLease(id))

        // 模拟崩溃 worker：租约已过期
        transaction {
            BotWebhookOutbox.update({ BotWebhookOutbox.id eq id }) {
                it[BotWebhookOutbox.leaseUntil] = System.currentTimeMillis() - 1L
            }
        }
        assertTrue(BotWebhookService.claimLease(id))
    }

    @Test
    fun `terminal rows are never claimable`() = runBlocking {
        setupDb()
        val delivered = "wh_test_c"
        BotWebhookService.insertOutbox(delivered, "bot_3", "https://example.com/hook", "tok", """{"e":3}""", 3L)
        assertTrue(BotWebhookService.claimLease(delivered))
        BotWebhookService.finalizeOutbox(delivered, "DELIVERED", 1)
        assertFalse(BotWebhookService.claimLease(delivered))

        val dead = "wh_test_d"
        BotWebhookService.insertOutbox(dead, "bot_4", "https://example.com/hook", "tok", """{"e":4}""", 4L)
        assertTrue(BotWebhookService.claimLease(dead))
        BotWebhookService.finalizeOutbox(dead, "DEAD", 3)
        assertFalse(BotWebhookService.claimLease(dead))
    }

    @Test
    fun `finalize only mutates row owned by this worker`() = runBlocking {
        setupDb()
        val id = "wh_test_e"
        BotWebhookService.insertOutbox(id, "bot_5", "https://example.com/hook", "tok", """{"e":5}""", 5L)
        assertTrue(BotWebhookService.claimLease(id))

        // 模拟租约被其他 worker 抢占
        transaction {
            BotWebhookOutbox.update({ BotWebhookOutbox.id eq id }) {
                it[BotWebhookOutbox.leaseOwner] = "other-worker"
            }
        }
        // 本 worker 的 finalize 不应影响他人持有的行
        BotWebhookService.finalizeOutbox(id, "DELIVERED", 1)
        val status = transaction {
            BotWebhookOutbox.selectAll().where { BotWebhookOutbox.id eq id }.single()[BotWebhookOutbox.status]
        }
        assertEquals("PENDING", status)
    }

    @Test
    fun `insertOutbox persists pending payload fields`() = runBlocking {
        setupDb()
        val id = "wh_test_insert"
        BotWebhookService.insertOutbox(id, "bot_6", "https://example.com/hook", "tok", """{"e":6}""", 6L)

        val row = transaction {
            BotWebhookOutbox.selectAll().where { BotWebhookOutbox.id eq id }.single()
        }
        assertEquals("bot_6", row[BotWebhookOutbox.botId])
        assertEquals("https://example.com/hook", row[BotWebhookOutbox.url])
        assertEquals("tok", row[BotWebhookOutbox.tokenHash])
        assertEquals("""{"e":6}""", row[BotWebhookOutbox.body])
        assertEquals(6L, row[BotWebhookOutbox.ts])
        assertEquals(0, row[BotWebhookOutbox.attempts])
        assertEquals("PENDING", row[BotWebhookOutbox.status])
        assertEquals(null, row[BotWebhookOutbox.leaseOwner])
        assertEquals(0L, row[BotWebhookOutbox.leaseUntil])
        assertTrue(row[BotWebhookOutbox.createdAt] > 0L)
        assertTrue(row[BotWebhookOutbox.updatedAt] > 0L)
    }

    @Test
    fun `replayStalePending enqueues only stale pending rows`() = runBlocking {
        setupDb()
        val now = System.currentTimeMillis()
        insertRow("wh_stale_pending", "PENDING", leaseOwner = null, leaseUntil = 0L)
        insertRow("wh_active_pending", "PENDING", leaseOwner = "other-worker", leaseUntil = now + 60_000L)
        insertRow("wh_replay_delivered", "DELIVERED", leaseOwner = null, leaseUntil = 0L)

        val previousState = BotWebhookService.lifecycleState
        val previousRuntime = BotWebhookService.runtime
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        BotWebhookService.lifecycleState = LifecycleState.RUNNING
        BotWebhookService.runtime = Runtime(scope, queue)
        try {
            BotWebhookService.replayStalePending()

            assertNotNull(queue.tryReceive().getOrNull(), "过期的 PENDING 应被重新入队")
            assertEquals(null, queue.tryReceive().getOrNull(), "活跃租约 PENDING 与终态行不得重放")
        } finally {
            BotWebhookService.lifecycleState = previousState
            BotWebhookService.runtime = previousRuntime
            scope.cancel()
        }
    }

    private fun insertRow(id: String, status: String, leaseOwner: String?, leaseUntil: Long) {
        val now = System.currentTimeMillis()
        transaction {
            if (BotApps.selectAll().where { BotApps.id eq "bot_replay" }.empty()) {
                BotApps.insert {
                    it[BotApps.id] = "bot_replay"
                    it[BotApps.ownerUserId] = "owner_replay"
                    it[BotApps.name] = "Replay bot"
                    it[BotApps.username] = "replay_bot"
                    it[BotApps.tokenHash] = "token"
                    it[BotApps.tokenPrefix] = "tok"
                    it[BotApps.enabled] = true
                    it[BotApps.createdAt] = now
                    it[BotApps.updatedAt] = now
                }
            }
            if (Users.selectAll().where { Users.id eq "owner_replay" }.empty()) {
                Users.insert {
                    it[Users.id] = "owner_replay"
                    it[Users.name] = "Replay owner"
                    it[Users.email] = "replay_owner@example.com"
                    it[Users.passwordHash] = "password"
                    it[Users.suspendedUntil] = 0L
                }
            }
            BotWebhookOutbox.insert {
                it[BotWebhookOutbox.id] = id
                it[botId] = "bot_replay"
                it[url] = "https://example.com/hook"
                it[tokenHash] = "tok"
                it[body] = """{"event":"$id"}"""
                it[ts] = 1L
                it[attempts] = 0
                it[BotWebhookOutbox.status] = status
                it[BotWebhookOutbox.leaseOwner] = leaseOwner
                it[BotWebhookOutbox.leaseUntil] = leaseUntil
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }
}
