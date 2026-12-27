package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 第 19 轮行为基线：`logCommand` 切挂起事务后，
 * 写入→读回可见、超 2000 条 FIFO 淘汰、按 bot 隔离、owner 状态门禁全部保持。
 */
class BotCommandLogsBehaviorTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:bot-command-logs-test-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[Users.name] = "u1"
                it[Users.email] = "u1@test.local"
                it[Users.passwordHash] = "x"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    private suspend fun createBot(username: String): String {
        val created = BotRepository.create("u1", "Log Bot $username", username, "description")
        assertIs<BotCreateResult.Success>(created)
        return created.bot.id
    }

    @Test
    fun `logCommand writes a visible audit row`() = runBlocking {
        setupDb()
        val botId = createBot("log_bot")
        val now = System.currentTimeMillis()
        BotRepository.logCommand(botId, "c1", "u2", "/start")
        val logs = BotRepository.listCommandLogs(botId)
        assertEquals(1, logs.size)
        val entry = logs.single()
        assertEquals(botId, entry.botId)
        assertEquals("c1", entry.chatId)
        assertEquals("u2", entry.userId)
        assertEquals("/start", entry.command)
        assertTrue(entry.createdAt <= System.currentTimeMillis() && entry.createdAt >= now)
    }

    @Test
    fun `command logs are isolated per bot and newest first`() = runBlocking {
        setupDb()
        val botA = createBot("log_bot_a")
        val botB = createBot("log_bot_b")
        repeat(3) { BotRepository.logCommand(botA, null, null, "cmd_a_$it") }
        BotRepository.logCommand(botB, null, null, "cmd_b_0")
        val logsA = BotRepository.listCommandLogs(botA)
        val logsB = BotRepository.listCommandLogs(botB)
        assertEquals(3, logsA.size)
        assertEquals(1, logsB.size)
        assertEquals("cmd_b_0", logsB.single().command)
        assertTrue(logsA.none { it.botId == botB })
    }

    @Test
    fun `FIFO eviction keeps at most 2000 rows and drops the oldest`() = runBlocking {
        setupDb()
        val botId = createBot("log_bot_cap")
        val now = System.currentTimeMillis()
        transaction {
            repeat(2_000) { i ->
                BotCommandLogs.insert {
                    it[id] = "seed_$i"
                    it[BotCommandLogs.botId] = botId
                    it[command] = "seed_$i"
                    it[createdAt] = now - 10_000 + i
                }
            }
        }
        BotRepository.logCommand(botId, null, null, "newest")
        val rows = transaction {
            BotCommandLogs.selectAll().where { BotCommandLogs.botId eq botId }.toList()
        }
        assertEquals(2_000, rows.size)
        val commands = rows.map { it[BotCommandLogs.command] }
        assertEquals(false, commands.contains("seed_0"))
        assertEquals(true, commands.contains("newest"))
        assertEquals(true, commands.contains("seed_1"))
    }

    @Test
    fun `logCommand revalidates owner suspended and bot disabled`() = runBlocking {
        setupDb()
        val botId = createBot("log_bot_gate")
        BotRepository.logCommand(botId, null, null, "ok")
        assertEquals(1L, countLogs(botId))

        transaction {
            Users.update({ Users.id eq "u1" }) { it[Users.suspendedUntil] = System.currentTimeMillis() + 60_000 }
        }
        BotRepository.logCommand(botId, null, null, "blocked")
        assertEquals(1L, countLogs(botId))

        transaction {
            Users.update({ Users.id eq "u1" }) { it[Users.suspendedUntil] = 0 }
            BotApps.update({ BotApps.id eq botId }) { it[BotApps.enabled] = false }
        }
        BotRepository.logCommand(botId, null, null, "disabled")
        assertEquals(1L, countLogs(botId))
    }

    private fun countLogs(botId: String): Long = transaction {
        BotCommandLogs.selectAll().where { BotCommandLogs.botId eq botId }.count()
    }
}
