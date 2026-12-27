package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 第 19 轮：`BotRepository.delete` 含群主转移。先把并发/所有权语义钉住，再切挂起事务：
 * 两个并发删除同一 bot 只能成功一次；失败方不得留下孤儿 `bot_update_inbox`/命令日志，
 * 成功方必须把群主转给人类成员。
 */
class BotDeleteConcurrencyTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:bot-delete-concurrency-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1" to "u1@test.local", "u2" to "u2@test.local").forEach { (id, email) ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = email
                    it[Users.passwordHash] = "x"
                }
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    private suspend fun seedOwnedBot(chatId: String): String {
        val created = BotRepository.create("u1", "Delete Bot $chatId", "delete_$chatId", "description")
        assertIs<BotCreateResult.Success>(created)
        val botId = created.bot.id
        val now = System.currentTimeMillis()
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = true
                it[Chats.groupName] = "group $chatId"
                it[memberRevision] = 1
            }
            listOf("u1", "u2", botId).forEach { uid ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = uid
                    it[ChatParticipants.joinedAt] = now
                    it[ChatParticipants.role] = if (uid == "u1") "OWNER" else "MEMBER"
                }
            }
        }
        return botId
    }

    @Test
    fun `two concurrent deletes of the same bot succeed once and leave no orphan inbox rows`() = runBlocking {
        setupDb()
        val chatId = "gcon"
        val botId = seedOwnedBot(chatId)
        BotRepository.enqueueUpdate(botId, """{"event":"pending"}""")
        BotRepository.logCommand(botId, chatId, null, "pending")

        val outcomes = listOf(
            async(Dispatchers.IO) { BotRepository.delete(botId, "u1") },
            async(Dispatchers.IO) { BotRepository.delete(botId, "u1") },
        ).awaitAll()

        assertEquals(1, outcomes.count { it }, "两个并发删除只能成功一次，实际=$outcomes")
        transaction {
            assertEquals(0L, BotApps.selectAll().where { BotApps.id eq botId }.count())
            assertEquals(0L, BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq botId }.count())
            assertEquals(0L, BotCommandLogs.selectAll().where { BotCommandLogs.botId eq botId }.count())
        }
        val roles = transaction {
            ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.toList()
                .filter { it[ChatParticipants.role] == "OWNER" }
                .map { it[ChatParticipants.userId] }
        }
        assertEquals(listOf("u1"), roles)
    }

    @Test
    fun `delete refuses a bot owned by another user and leaves rows intact`() = runBlocking {
        setupDb()
        val chatId = "gother"
        val botId = seedOwnedBot(chatId)
        BotRepository.enqueueUpdate(botId, """{"event":"keep"}""")
        assertEquals(false, BotRepository.delete(botId, "u2"))
        transaction {
            assertEquals(1L, BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq botId }.count())
            assertEquals(1L, BotApps.selectAll().where { BotApps.id eq botId }.count())
        }
        assertTrue(BotRepository.delete(botId, "u1"))
        transaction {
            assertEquals(0L, BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq botId }.count())
        }
    }
}
