package com.maodouchat.server.service

import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.BotRepository
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * bot_webhook_outbox 终态行保留策略：DELIVERED 7 天、DEAD 30 天，PENDING 永不清理
 *（仍待重放，删了就丢事件）。
 */
class BotWebhookOutboxRetentionTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:webhook-outbox-retention-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterTest
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `purge removes only terminal rows past their retention windows`() = runBlocking {
        setupDb()
        insertRow("old-delivered", "DELIVERED", 10L)
        insertRow("old-dead", "DEAD", 40L)
        insertRow("old-pending", "PENDING", 365L)
        insertRow("recent-delivered", "DELIVERED", 1L)
        insertRow("mid-dead", "DEAD", 10L)

        val deleted = BotRepository.purgeOldWebhookOutbox()

        assertEquals(2, deleted, "只应删除 early DELIVERED 与 early DEAD")
        assertEquals(
            setOf("old-pending", "recent-delivered", "mid-dead"),
            remainingIds(),
            "PENDING 永不删；7 天内的 DELIVERED 与 30 天内的 DEAD 必须保留",
        )
    }

    @Test
    fun `retention windows are parameters`() = runBlocking {
        setupDb()
        insertRow("delivered-2d", "DELIVERED", 2L)
        insertRow("dead-2d", "DEAD", 2L)

        val deleted = BotRepository.purgeOldWebhookOutbox(deliveredRetentionDays = 1, deadRetentionDays = 1)

        assertEquals(2, deleted)
        assertEquals(emptySet(), remainingIds())
    }

    private fun insertRow(id: String, status: String, ageDays: Long) {
        val createdAt = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(ageDays)
        transaction {
            BotWebhookOutbox.insert {
                it[BotWebhookOutbox.id] = id
                it[botId] = "bot_retention"
                it[url] = "https://example.com/hook"
                it[tokenHash] = "tok"
                it[body] = """{"event":"$id"}"""
                it[ts] = 1L
                it[attempts] = 1
                it[BotWebhookOutbox.status] = status
                it[leaseOwner] = null
                it[leaseUntil] = 0L
                it[BotWebhookOutbox.createdAt] = createdAt
                // 保留期按 createdAt 起算：updatedAt 故意保持近期，防止实现误用 updatedAt。
                it[updatedAt] = System.currentTimeMillis()
            }
        }
    }

    private fun remainingIds(): Set<String> = transaction {
        BotWebhookOutbox.selectAll()
            .map { it[BotWebhookOutbox.id] }
            .toSet()
    }
}
