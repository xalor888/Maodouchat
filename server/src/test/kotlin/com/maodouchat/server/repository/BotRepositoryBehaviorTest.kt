package com.maodouchat.server.repository

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotRepositoryBehaviorTest {

    private var database: Database? = null

    private val dbUrl =
        "jdbc:h2:mem:bot-repo-r13-test-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"

    private fun setupDb() {
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("owner1", "owner2", "member1").forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { db -> TransactionManager.closeAndUnregister(db) }
        database = null
    }

    private suspend fun createBot(ownerId: String, username: String, name: String = "Bot $username"): BotDto {
        val created = BotRepository.create(ownerId, name, username, "behavior test bot")
        assertIs<BotCreateResult.Success>(created)
        return created.bot
    }

    private fun seedGroup(chatId: String, vararg memberIds: String, chatType: String = ChatType.GROUP) {
        val now = System.currentTimeMillis()
        transaction {
            Chats.insert {
                it[id] = chatId
                it[isGroup] = true
                it[Chats.chatType] = chatType
                it[groupName] = "Group $chatId"
            }
            memberIds.forEach { memberId ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[userId] = memberId
                    it[joinedAt] = now
                }
            }
        }
    }

    @Test
    fun `create enforces owner state and regenerateToken rotates stored hash`() = runBlocking {
        setupDb()
        assertEquals(OwnerInvalid, BotRepository.create("missing", "Ghost", "ghost_bot", null))

        transaction {
            Users.update({ Users.id eq "owner2" }) {
                it[suspendedUntil] = System.currentTimeMillis() + 60_000L
            }
        }
        assertEquals(OwnerInvalid, BotRepository.create("owner2", "Blocked", "blocked_bot", null))

        val bot = createBot("owner1", "rotate_bot")
        val initialToken = assertNotNull(bot.tokenOnce)
        val initialHash = assertNotNull(BotRepository.getTokenHash(bot.id))
        assertNull(BotRepository.getTokenHash("bot_missing"))

        assertNull(BotRepository.regenerateToken(bot.id, "member1"))
        val rotated = assertNotNull(BotRepository.regenerateToken(bot.id, "owner1"))
        val rotatedToken = assertNotNull(rotated.tokenOnce)
        val rotatedHash = assertNotNull(BotRepository.getTokenHash(bot.id))

        assertNotEquals(initialToken, rotatedToken)
        assertNotEquals(initialHash, rotatedHash)
        assertNull(BotRepository.authenticate(initialToken))
        assertEquals(bot.id, BotRepository.authenticate(rotatedToken)?.id)

        transaction {
            Users.update({ Users.id eq "owner1" }) {
                it[suspendedUntil] = System.currentTimeMillis() + 60_000L
            }
        }
        assertNull(BotRepository.regenerateToken(bot.id, "owner1"))
    }

    @Test
    fun `webhook and webAppUrl enforce validation ownership and deliverability gates`() = runBlocking {
        setupDb()
        val bot = createBot("owner1", "hook_bot")

        assertNull(BotRepository.setWebhook(bot.id, "owner1", "http://example.com/hook"))
        assertNull(BotRepository.setWebhook(bot.id, "member1", "https://example.com/hook"))
        assertEquals(
            "https://example.com/hook",
            BotRepository.setWebhook(bot.id, "owner1", "https://example.com/hook")?.webhookUrl,
        )
        assertEquals(
            "https://example.com/token-hook",
            BotRepository.setWebhookByToken(bot.id, "https://example.com/token-hook")?.webhookUrl,
        )
        assertNull(BotRepository.setWebhookByToken(bot.id, "https://127.0.0.1/internal"))

        assertNull(BotRepository.setWebAppUrl(bot.id, "owner1", "http://mini.example.com/app"))
        assertNull(BotRepository.setWebAppUrl(bot.id, "owner1", "https://mini.example.com/app#frag"))
        assertNull(BotRepository.setWebAppUrl(bot.id, "member1", "https://mini.example.com/app"))
        assertEquals(
            "https://mini.example.com/app",
            BotRepository.setWebAppUrl(bot.id, "owner1", "https://mini.example.com/app")?.webAppUrl,
        )
        assertEquals(null, BotRepository.setWebAppUrl(bot.id, "owner1", null)?.webAppUrl)

        assertTrue(BotRepository.isBotDeliverable(bot.id))
        transaction {
            Users.update({ Users.id eq "owner1" }) {
                it[messageRestrictedUntil] = System.currentTimeMillis() + 60_000L
            }
        }
        assertFalse(BotRepository.isBotDeliverable(bot.id))
        assertNull(BotRepository.setWebhookByToken(bot.id, "https://example.com/blocked"))
    }

    @Test
    fun `chat bot queries sort entries and hide disabled or restricted bots`() = runBlocking {
        setupDb()
        val botZebra = createBot("owner1", "zebra_bot", "Zebra")
        val botAlpha = createBot("owner1", "alpha_bot", "Alpha")
        val botRestricted = createBot("owner2", "restricted_bot", "Restricted")
        val botDisabled = createBot("owner1", "disabled_bot", "Disabled")

        assertNotNull(BotRepository.setMyCommands(botAlpha.id, listOf(BotCommandDef("zeta", "z"), BotCommandDef("alpha", "a"))))
        assertNotNull(BotRepository.setMyCommands(botZebra.id, listOf(BotCommandDef("run", "r"))))
        assertNotNull(BotRepository.setAdminEnabled(botDisabled.id, enabled = false))
        transaction {
            Users.update({ Users.id eq "owner2" }) {
                it[messageRestrictedUntil] = System.currentTimeMillis() + 60_000L
            }
        }
        seedGroup("chat_q", "owner1", "member1", botZebra.id, botAlpha.id, botRestricted.id, botDisabled.id)

        val bots = BotRepository.listEnabledBotsInChat("chat_q")
        assertEquals(listOf("alpha_bot", "zebra_bot"), bots.map { bot -> bot.username })

        val commands = BotRepository.listCommandsForChat("chat_q")
        assertEquals(
            listOf("alpha_bot:alpha", "alpha_bot:zeta", "zebra_bot:run"),
            commands.map { item -> "${item.username}:${item.command}" },
        )

        assertEquals(botAlpha.id, BotRepository.findEnabledBotByUsername("ALPHA_BOT")?.id)
        assertNull(BotRepository.findEnabledBotByUsername("restricted_bot"))
        assertNull(BotRepository.findEnabledBotByUsername("disabled_bot"))
        assertNull(BotRepository.findEnabledBotByUsername("1invalid"))
    }

    @Test
    fun `enqueueCallbackIfAuthorized and enqueueUserCommand validate membership and payload atomically`() = runBlocking {
        setupDb()
        val targetBot = createBot("owner1", "target_bot")
        val otherBot = createBot("owner1", "other_bot")
        seedGroup("chat_cb", "owner1", "member1", targetBot.id, otherBot.id)
        seedGroup("chat_secret", "owner1", targetBot.id, chatType = ChatType.SECRET)

        val now = System.currentTimeMillis()
        val validMessageId = "msg_valid"
        val wrongSenderMessageId = "msg_wrong_sender"
        transaction {
            ServiceMessages.insert {
                it[id] = validMessageId
                it[chatId] = "chat_cb"
                it[senderId] = targetBot.id
                it[content] = """Pick<meta>{"inlineKeyboard":[[{"callbackData":"approve_1"}]]}</meta>"""
                it[type] = "TEXT"
                it[timestamp] = now
            }
            ServiceMessages.insert {
                it[id] = wrongSenderMessageId
                it[chatId] = "chat_cb"
                it[senderId] = otherBot.id
                it[content] = """Pick<meta>{"inlineKeyboard":[[{"callbackData":"approve_1"}]]}</meta>"""
                it[type] = "TEXT"
                it[timestamp] = now
            }
        }

        val oversized = "x".repeat(MAX_UPDATE_JSON_CHARS + 1)
        BotRepository.enqueueUpdate(targetBot.id, oversized)
        assertEquals(0L, BotRepository.countPendingUpdates(targetBot.id))

        assertFalse(
            BotRepository.enqueueCallbackIfAuthorized("chat_cb", "owner2", targetBot.id, validMessageId, "approve_1", "{}"),
        )
        assertFalse(
            BotRepository.enqueueCallbackIfAuthorized("chat_cb", "member1", targetBot.id, wrongSenderMessageId, "approve_1", "{}"),
        )
        assertFalse(
            BotRepository.enqueueCallbackIfAuthorized("chat_cb", "member1", targetBot.id, validMessageId, "tampered", "{}"),
        )
        assertFalse(
            BotRepository.enqueueCallbackIfAuthorized("chat_cb", "member1", targetBot.id, validMessageId, "approve_1", oversized),
        )
        assertTrue(
            BotRepository.enqueueCallbackIfAuthorized(
                "chat_cb",
                "member1",
                targetBot.id,
                validMessageId,
                "approve_1",
                """{"update_type":"callback_query"}""",
            ),
        )
        assertEquals(1L, BotRepository.countPendingUpdates(targetBot.id))
        assertEquals("callback:approve_1", BotRepository.listCommandLogs(targetBot.id).single().command)

        assertTrue(BotRepository.enqueueUserCommand("chat_secret", "owner1", "/start").isEmpty())
        assertTrue(BotRepository.enqueueUserCommand("chat_cb", "owner2", "/start").isEmpty())
        val routed = BotRepository.enqueueUserCommand("chat_cb", "member1", "/ping@other_bot arg1")
        assertEquals(1, routed.size)
        assertEquals(otherBot.id, routed.single().first)
        assertEquals("/ping", BotRepository.listCommandLogs(otherBot.id).single().command)
        assertEquals(1L, BotRepository.countPendingUpdates(otherBot.id))
    }

    @Test
    fun `admin queries and retention purges respect ordering and cutoffs`() = runBlocking {
        setupDb()
        val firstBot = createBot("owner1", "first_bot")
        val secondBot = createBot("owner1", "second_bot")
        seedGroup("chat_a", "owner1", firstBot.id)
        seedGroup("chat_b", "owner1", firstBot.id)

        assertEquals(setOf("chat_a", "chat_b"), BotRepository.groupChatIdsFor(firstBot.id).toSet())
        assertEquals(2, BotRepository.adminList(limit = 10, offset = 0).size)
        assertEquals(1, BotRepository.adminList(limit = 1, offset = 1).size)
        assertFalse(assertNotNull(BotRepository.setAdminEnabled(secondBot.id, enabled = false)).enabled)
        assertNull(BotRepository.setAdminEnabled("bot_missing", enabled = true))

        val now = System.currentTimeMillis()
        val staleInboxAt = now - 31L * 86_400_000L
        val staleLogAt = now - 181L * 86_400_000L
        transaction {
            BotUpdateInbox.insert {
                it[botId] = firstBot.id
                it[updateJson] = """{"kind":"stale"}"""
                it[createdAt] = staleInboxAt
            }
            BotUpdateInbox.insert {
                it[botId] = firstBot.id
                it[updateJson] = """{"kind":"fresh"}"""
                it[createdAt] = now
            }
            BotCommandLogs.insert {
                it[id] = "bcl_stale_" + UUID.randomUUID().toString().replace("-", "").take(10)
                it[botId] = firstBot.id
                it[command] = "/old"
                it[createdAt] = staleLogAt
            }
            BotCommandLogs.insert {
                it[id] = "bcl_fresh_" + UUID.randomUUID().toString().replace("-", "").take(10)
                it[botId] = firstBot.id
                it[command] = "/new"
                it[createdAt] = now
            }
        }

        assertEquals(1, BotRepository.purgeOldInbox(retentionDays = 30))
        assertEquals(1, BotRepository.purgeOldCommandLogs(retentionDays = 180))

        val remainingInbox = transaction {
            BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq firstBot.id }.map { it[BotUpdateInbox.updateJson] }
        }
        val remainingLogs = transaction {
            BotCommandLogs.selectAll().where { BotCommandLogs.botId eq firstBot.id }.map { it[BotCommandLogs.command] }
        }
        assertEquals(listOf("""{"kind":"fresh"}"""), remainingInbox)
        assertEquals(listOf("/new"), remainingLogs)
    }
}
