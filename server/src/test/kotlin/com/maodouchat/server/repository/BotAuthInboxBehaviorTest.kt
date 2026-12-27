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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第 19 轮行为基线：`authenticate` / `get` / `listByOwner` 与收件箱计数切挂起事务后，
 * token 校验、owner 状态门禁、计数/拉取/删除的返回语义逐字保持。
 */
class BotAuthInboxBehaviorTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:bot-auth-inbox-test-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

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

    private suspend fun createBot(username: String): BotDto {
        val created = BotRepository.create("u1", "Auth Bot $username", username, "description")
        assertIs<BotCreateResult.Success>(created)
        return created.bot
    }

    @Test
    fun `authenticate resolves the token and rejects disabled or suspended owners`() = runBlocking {
        setupDb()
        val bot = createBot("auth_bot")
        val token = assertNotNull(bot.tokenOnce)
        val resolved = BotRepository.authenticate(token)
        assertEquals(bot.id, resolved?.id)
        assertNull(BotRepository.authenticate("mdc_not_a_real_token"))
        assertNull(BotRepository.authenticate(""))

        transaction {
            Users.update({ Users.id eq "u1" }) { it[Users.suspendedUntil] = System.currentTimeMillis() + 60_000 }
        }
        assertNull(BotRepository.authenticate(token))

        transaction {
            Users.update({ Users.id eq "u1" }) { it[Users.suspendedUntil] = 0 }
            BotApps.update({ BotApps.id eq bot.id }) { it[BotApps.enabled] = false }
        }
        assertNull(BotRepository.authenticate(token))
    }

    @Test
    fun `listByOwner and get are owner scoped`() = runBlocking {
        setupDb()
        val botA = createBot("auth_list_a")
        val botB = createBot("auth_list_b")
        val owned = BotRepository.listByOwner("u1").map { it.id }.toSet()
        assertEquals(setOf(botA.id, botB.id), owned)
        assertTrue(BotRepository.listByOwner("u404").isEmpty())
        assertEquals(botA.id, BotRepository.get(botA.id)?.id)
        assertNull(BotRepository.get("bot_missing"))
    }

    @Test
    fun `inbox count fetch and delete preserve offsets and gates`() = runBlocking {
        setupDb()
        val bot = createBot("auth_inbox")
        repeat(3) { BotRepository.enqueueUpdate(bot.id, """{"seq":$it}""") }
        assertEquals(3L, BotRepository.countPendingUpdates(bot.id))
        assertEquals(3, BotRepository.getUpdates(bot.id).size)
        val rows = BotRepository.getUpdates(bot.id)
        assertEquals(listOf(1L, 2L, 3L), rows.map { it.first })
        assertEquals(2, BotRepository.getUpdates(bot.id, offset = rows[0].first).size)
        assertEquals(2, BotRepository.deleteUpdates(bot.id, rows[1].first))
        assertEquals(1L, BotRepository.countPendingUpdates(bot.id))
        assertEquals(rows[2].second, BotRepository.getUpdates(bot.id).single().second)

        transaction {
            Users.update({ Users.id eq "u1" }) { it[Users.suspendedUntil] = System.currentTimeMillis() + 60_000 }
        }
        assertEquals(0L, BotRepository.countPendingUpdates(bot.id))
        assertTrue(BotRepository.getUpdates(bot.id).isEmpty())
        assertEquals(0, BotRepository.deleteUpdates(bot.id, Long.MAX_VALUE))
    }

    @Test
    fun `command log rows do not leak between auth and inbox paths`() = runBlocking {
        setupDb()
        val bot = createBot("auth_mix")
        BotRepository.logCommand(bot.id, null, null, "ping")
        assertEquals(1, BotRepository.listCommandLogs(bot.id).size)
        assertEquals(0L, BotRepository.countPendingUpdates(bot.id))
        transaction {
            assertEquals(1L, BotCommandLogs.selectAll().where { BotCommandLogs.botId eq bot.id }.count())
        }
    }
}
