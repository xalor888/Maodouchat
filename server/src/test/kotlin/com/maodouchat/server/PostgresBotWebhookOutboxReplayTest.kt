package com.maodouchat.server

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.service.BotWebhookService
import com.maodouchat.server.service.LifecycleState
import com.maodouchat.server.service.Runtime
import com.maodouchat.server.service.replayStalePending
import com.maodouchat.server.service.replayStalePendingPage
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
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P1-SRV-15：真实 PostgreSQL 下验证 BotWebhookOutbox 重放：
 * - 只重放 PENDING 且租约过期/未认领的行；
 * - 过滤 Bot 未 enabled、owner 已删除/封禁的条目；
 * - 按 created_at/id 游标有界分页，不在单次调用里全表重放。
 */
@Tag("postgres")
class PostgresBotWebhookOutboxReplayTest {

    private fun <T> withPostgresSchema(block: () -> T): T {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?: "jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=maodouchat_test&password=maodouchat_test_password"
        val schema = "maodou_replay_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_replay_[a-f0-9]{12}$")))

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
    fun `replay filters disabled bots and banned owners and only enqueues stale pending rows`() = runBlocking {
        withPostgresSchema {
            val now = System.currentTimeMillis()
            seedOwner("owner_active", now)
            seedOwner("owner_banned", now + 86_400_000L)
            seedBot("bot_active", "owner_active", enabled = true, now = now)
            seedBot("bot_disabled", "owner_active", enabled = false, now = now)
            seedBot("bot_banned_owner", "owner_banned", enabled = true, now = now)

            insertOutbox("out_active", "bot_active", now)
            insertOutbox("out_disabled", "bot_disabled", now)
            insertOutbox("out_banned_owner", "bot_banned_owner", now)
            insertOutbox("out_active_lease", "bot_active", now, leaseOwner = "other", leaseUntil = now + 60_000L)
            insertOutbox("out_delivered", "bot_active", now, status = "DELIVERED")

            val enqueued = withCapturedQueue {
                BotWebhookService.replayStalePending()
            }

            assertEquals(1, enqueued, "只应重放活跃 Bot 且租约过期的 PENDING 行")
        }
    }

    @Test
    fun `replay is paginated by createdAt and id cursor`() = runBlocking {
        withPostgresSchema {
            val now = System.currentTimeMillis()
            seedOwner("owner_page", now)
            seedBot("bot_page", "owner_page", enabled = true, now = now)
            val createdAt = now
            insertOutbox("page_a", "bot_page", now, createdAt = createdAt)
            insertOutbox("page_b", "bot_page", now, createdAt = createdAt + 1L)
            insertOutbox("page_c", "bot_page", now, createdAt = createdAt + 2L)

            val firstPage = withCapturedQueue {
                BotWebhookService.replayStalePendingPage(limit = 2, afterCreatedAt = null, afterId = null)
            }
            assertEquals(2, firstPage, "第一页按 created_at/id 升序返回有界批次")

            val secondPage = withCapturedQueue {
                BotWebhookService.replayStalePendingPage(
                    limit = 2,
                    afterCreatedAt = createdAt + 1L,
                    afterId = "page_b",
                )
            }
            assertEquals(1, secondPage, "游标必须跳过已返回行并继续取下一页")
        }
    }

    private fun seedOwner(id: String, suspendedUntil: Long) {
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = "$id@example.com"
                it[Users.passwordHash] = "password"
                it[Users.suspendedUntil] = suspendedUntil
            }
        }
    }

    private fun seedBot(id: String, ownerUserId: String, enabled: Boolean, now: Long) {
        transaction {
            BotApps.insert {
                it[BotApps.id] = id
                it[BotApps.ownerUserId] = ownerUserId
                it[BotApps.name] = id
                it[BotApps.username] = "${id}_user"
                it[BotApps.tokenHash] = "token"
                it[BotApps.tokenPrefix] = "tok"
                it[BotApps.enabled] = enabled
                it[BotApps.createdAt] = now
                it[BotApps.updatedAt] = now
            }
        }
    }

    private fun insertOutbox(
        id: String,
        botId: String,
        now: Long,
        createdAt: Long = now,
        status: String = "PENDING",
        leaseOwner: String? = null,
        leaseUntil: Long = 0L,
    ) {
        transaction {
            BotWebhookOutbox.insert {
                it[BotWebhookOutbox.id] = id
                it[BotWebhookOutbox.botId] = botId
                it[BotWebhookOutbox.url] = "https://example.com/hook"
                it[BotWebhookOutbox.tokenHash] = "token"
                it[BotWebhookOutbox.body] = """{"event":"$id"}"""
                it[BotWebhookOutbox.ts] = 1L
                it[BotWebhookOutbox.attempts] = 0
                it[BotWebhookOutbox.status] = status
                it[BotWebhookOutbox.leaseOwner] = leaseOwner
                it[BotWebhookOutbox.leaseUntil] = leaseUntil
                it[BotWebhookOutbox.createdAt] = createdAt
                it[BotWebhookOutbox.updatedAt] = now
            }
        }
    }

    private fun withCapturedQueue(block: suspend () -> Unit): Int = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        val previousState = BotWebhookService.lifecycleState
        val previousRuntime = BotWebhookService.runtime
        BotWebhookService.lifecycleState = LifecycleState.RUNNING
        BotWebhookService.runtime = Runtime(scope, queue)
        try {
            block()
            countQueued(queue)
        } finally {
            BotWebhookService.lifecycleState = previousState
            BotWebhookService.runtime = previousRuntime
            scope.cancel()
        }
    }

    private fun countQueued(queue: Channel<suspend () -> Unit>): Int {
        var count = 0
        while (queue.tryReceive().isSuccess) count++
        return count
    }
}
