package com.maodouchat.server.repository

import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.ServiceMessageReactions
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.insertMessagingV2MessageFixture
import com.maodouchat.server.service.BotWebhookService
import com.maodouchat.server.service.notifyChatEvent
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 第 18 轮行为安全网：Bot 消息写入/编辑/删除/表情/置顶/星标从阻塞事务切到
 * `suspend` + `serverTransaction` 前后，可观察行为必须逐字一致。
 *
 * 断言全部落在真实数据库行与 bot 收件箱上（不 mock）：消息行、会话预览、事件通知三处。
 */
class ServiceMessageWriteBehaviorTest {

    private var database: Database? = null

    private fun setupDb() {
        val url = "jdbc:h2:mem:svc-write-${COUNTER.incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
            }
            Users.insert {
                it[id] = "u2"
                it[name] = "u2"
                it[email] = "u2@test.local"
                it[passwordHash] = "x"
            }
        }
    }

    @AfterEach
    fun tearDownDb() {
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    private fun createBot(username: String): String {
        val created = runBlocking { BotRepository.create("u1", "Bot $username", username, null) }
        assertIs<BotCreateResult.Success>(created)
        return created.bot.id
    }

    private fun seedChat(chatId: String, isGroup: Boolean, vararg members: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = isGroup
            }
            members.forEach { member ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = member
                    it[ChatParticipants.role] = if (member == members.first()) "OWNER" else "MEMBER"
                    it[ChatParticipants.joinedAt] = 1_000L
                }
            }
        }
    }

    private fun seedChannel(chatId: String, vararg members: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = true
                it[Chats.chatType] = "CHANNEL"
            }
            members.forEach { member ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = member
                    it[ChatParticipants.role] = if (member == members.first()) "OWNER" else "MEMBER"
                    it[ChatParticipants.joinedAt] = 1_000L
                }
            }
        }
    }

    @Test
    fun `channel publishing is owner admin only at the repository boundary`() {
        setupDb()
        val bot = createBot("channel_publish_bot")
        val repo = ServiceMessageRepository()
        seedChannel("ch-member", "u1", bot)
        seedChannel("ch-owner", bot)
        seedChannel("ch-admin", "u1", bot)
        transaction {
            ChatParticipants.update({
                (ChatParticipants.chatId eq "ch-admin") and (ChatParticipants.userId eq bot)
            }) {
                it[ChatParticipants.role] = "ADMIN"
            }
        }

        assertFailsWith<ChannelPublishForbiddenException> {
            runBlocking { repo.insert("svc-denied", "ch-member", bot, "nope", 1_000L, "TEXT") }
        }
        assertFailsWith<ChannelPublishForbiddenException> {
            runBlocking {
                repo.publish(
                    id = "svc-denied-publish",
                    chatId = "ch-member",
                    botUserId = bot,
                    content = "nope",
                    timestamp = 1_000L,
                    recipientUserIds = setOf("u1"),
                )
            }
        }
        assertTrue(runBlocking { repo.insert("svc-owner", "ch-owner", bot, "owner", 1_000L, "TEXT") })
        assertTrue(runBlocking { repo.insert("svc-admin", "ch-admin", bot, "admin", 1_000L, "TEXT") })

        seedChat("g-member", isGroup = true, "u1", bot)
        assertTrue(runBlocking { repo.insert("svc-group", "g-member", bot, "group", 1_000L, "TEXT") })
    }

    @Test
    fun `insert writes the message row chats preview and bot inbox event`() {
        setupDb()
        val sender = createBot("write_bot")
        val watcher = createBot("notify_bot")
        seedChat("c1", isGroup = true, sender, watcher, "u1")

        val inserted = runBlocking {
            ServiceMessageRepository().insert("svc_m1", "c1", sender, "hello world", 1_000L, "TEXT")
        }
        assertTrue(inserted, "service 消息插入应成功")

        transaction {
            val row = ServiceMessages.selectAll().where { ServiceMessages.id eq "svc_m1" }.single()
            assertEquals("hello world", row[ServiceMessages.content])
            assertEquals(sender, row[ServiceMessages.senderId])
            assertEquals("TEXT", row[ServiceMessages.type])
            val chat = Chats.selectAll().where { Chats.id eq "c1" }.single()
            assertEquals("hello world", chat[Chats.lastMessage], "插入必须同步刷新会话预览")
            assertEquals("TEXT", chat[Chats.lastMessageType])
            assertEquals(1_000L, chat[Chats.lastMessageTime])
        }

        runBlocking {
            BotWebhookService.notifyChatEvent(
                chatId = "c1",
                event = "bot_message",
                messageId = "svc_m1",
                senderId = sender,
                type = "TEXT",
                textPreview = "hello world",
            )
        }
        transaction {
            val updates = BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId eq watcher }
                .map { it[BotUpdateInbox.updateJson] }
            assertEquals(1, updates.size, "非发送者 bot 应收到一条事件通知")
            assertTrue(updates.single().contains("\"event\":\"bot_message\""), updates.single())
            assertTrue(updates.single().contains("\"messageId\":\"svc_m1\""), updates.single())
            assertTrue(
                BotUpdateInbox.selectAll().where { BotUpdateInbox.botId eq sender }.empty(),
                "发送者自己不得收到事件回声（防 bot 自触发循环）",
            )
        }
    }

    @Test
    fun `edit keeps content and delete clears reactions stars and pins`() {
        setupDb()
        val bot = createBot("mutation_bot")
        seedChat("c1", isGroup = true, bot, "u1")
        runBlocking { ServiceMessageRepository().insert("svc_m1", "c1", bot, "original", 1_000L, "TEXT") }
        transaction { insertMessagingV2MessageFixture("svc_m1", "c1", bot, 1_000L) }

        val repo = ServiceMessageRepository()
        val edited = runBlocking { repo.editOwn("svc_m1", bot, "edited body", 1_500L) }
        assertNotNull(edited)
        assertEquals("edited body", edited.content)
        assertEquals(1_500L, edited.editedAt)
        transaction {
            val row = ServiceMessages.selectAll().where { ServiceMessages.id eq "svc_m1" }.single()
            assertEquals("edited body", row[ServiceMessages.content])
            assertEquals(1_500L, row[ServiceMessages.editedAt])
        }

        val first = runBlocking { repo.setReaction("svc_m1", bot, "x") }
        assertEquals(listOf("x"), first!!.map { it.emoji })
        val second = runBlocking { repo.setReaction("svc_m1", bot, "y") }
        assertEquals(listOf("y"), second!!.map { it.emoji }, "同一 bot 的反应是覆盖而非追加")

        runBlocking { StarMessageRepository().toggleStar("u1", "svc_m1") }
        val pinned = runBlocking { PinnedMessageRepository().toggle("c1", "svc_m1", bot, actorIsManager = true) }
        assertEquals(PinResult.PINNED, pinned.result)

        val deleted = runBlocking { repo.deleteOwn("svc_m1", bot) }
        assertNotNull(deleted)
        transaction {
            val row = ServiceMessages.selectAll().where { ServiceMessages.id eq "svc_m1" }.single()
            assertEquals("", row[ServiceMessages.content])
            assertNotNull(row[ServiceMessages.deletedAt])
            assertTrue(
                ServiceMessageReactions.selectAll().where { ServiceMessageReactions.messageId eq "svc_m1" }.empty(),
            )
            assertTrue(StarMessages.selectAll().where { StarMessages.messageId eq "svc_m1" }.empty())
            assertTrue(PinnedMessages.selectAll().where { PinnedMessages.messageId eq "svc_m1" }.empty())
        }
        assertNull(runBlocking { repo.getById("svc_m1") }, "软删除后正常读取不再返回该消息")
    }

    @Test
    fun `pin toggle honours repeat toggle limit and clear`() {
        setupDb()
        val admin = createBot("pin_bot")
        seedChat("g1", isGroup = true, admin, "u1")
        transaction {
            (0..20).forEach { index ->
                insertMessagingV2MessageFixture("m$index", "g1", admin, 1_000L + index)
            }
            insertMessagingV2MessageFixture("evt1", "g1", admin, 2_000L, kind = "EVENT", recordClass = "EVENT")
        }

        val repo = PinnedMessageRepository()
        val first = runBlocking { repo.toggle("g1", "m0", admin, actorIsManager = true) }
        assertEquals(PinResult.PINNED, first.result)
        assertEquals(listOf("m0"), first.pins.map { it.messageId })
        val again = runBlocking { repo.toggle("g1", "m0", admin, actorIsManager = true) }
        assertEquals(PinResult.UNPINNED, again.result, "重复置顶同一消息应变为取消置顶")
        assertTrue(again.pins.isEmpty())

        (0 until 20).forEach { index ->
            val outcome = runBlocking { repo.toggle("g1", "m$index", admin, actorIsManager = true) }
            assertEquals(PinResult.PINNED, outcome.result, "第 $index 条应能置顶")
        }
        val overLimit = runBlocking { repo.toggle("g1", "m20", admin, actorIsManager = true) }
        assertEquals(PinResult.LIMIT, overLimit.result)
        assertEquals(PinnedMessageRepository.MAX_PINS_PER_CHAT, overLimit.pins.size)

        val notPinnable = runBlocking { repo.toggle("g1", "evt1", admin, actorIsManager = true) }
        assertEquals(PinResult.NOT_PINNABLE, notPinnable.result)

        val cleared = runBlocking { repo.clearAll("g1", admin, actorIsManager = true) }
        assertEquals(PinResult.UNPINNED, cleared.result)
        assertTrue(cleared.pins.isEmpty())
        transaction {
            assertTrue(PinnedMessages.selectAll().where { PinnedMessages.chatId eq "g1" }.empty())
        }
    }

    @Test
    fun `star toggle is idempotent and starred list is newest first`() {
        setupDb()
        seedChat("c1", isGroup = true, "u1", "u2")
        transaction {
            insertMessagingV2MessageFixture("sm1", "c1", "u2", 1_000L)
            insertMessagingV2MessageFixture("sm2", "c1", "u2", 2_000L)
        }

        val repo = StarMessageRepository()
        assertEquals(true, runBlocking { repo.toggleStar("u1", "sm1") })
        assertEquals(false, runBlocking { repo.toggleStar("u1", "sm1") }, "二次切换应取消星标")
        assertEquals(true, runBlocking { repo.toggleStar("u1", "sm1") })
        assertEquals(true, runBlocking { repo.toggleStar("u1", "sm2") })
        transaction {
            StarMessages.update({ (StarMessages.userId eq "u1") and (StarMessages.messageId eq "sm1") }) {
                it[starredAt] = 100L
            }
            StarMessages.update({ (StarMessages.userId eq "u1") and (StarMessages.messageId eq "sm2") }) {
                it[starredAt] = 200L
            }
        }

        assertEquals(
            listOf("sm2", "sm1"),
            runBlocking { repo.getStarredMessages("u1") }.map { it.messageId },
            "星标列表按 starredAt 倒序",
        )
        assertEquals(
            listOf("sm2", "sm1"),
            runBlocking { repo.getStarredMessages("u1", "c1") }.map { it.messageId },
        )
        assertTrue(runBlocking { repo.getStarredMessages("u1", "cX") }.isEmpty())
        assertNull(runBlocking { repo.toggleStar("u1", "missing") }, "不存在的消息不能星标")
    }

    private companion object {
        val COUNTER = AtomicInteger()
    }
}
