package com.maodouchat.server

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.ServiceMessageReactions
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.UserTagAssignments
import com.maodouchat.server.db.UserTags
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.deleteMessagingV2ConversationInTx
import com.maodouchat.server.db.deleteMessagingV2ParticipantStateInTx
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.StarMessageRepository
import com.maodouchat.server.repository.UserTagRepository
import com.maodouchat.server.repository.listUsersByTag
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * 真实 PostgreSQL 上的无界 `IN (...)` 回归。
 *
 * 每个用例都造 65,536 行。当前 pgjdbc 42.7.15 的真实上限是 65,535 个参数
 * （实测 65,535 可执行、65,536 报 `PreparedStatement can have at most 65,535 parameters`）：
 * - 退群/解散/注销的 V2 清理路径；
 * - 收藏消息的“排除全平台密聊”查询；
 * - 标签下用户搜索的“先取全部匹配 userId 再 IN”查询。
 *
 * 旧实现会在 `Bind` 阶段抛 `Tried to send an out-of-range integer as a 2-byte value`；
 * 修复后必须返回/删除成功。断言只在真实 PG 上有意义（H2 不受该参数上限约束）。
 */
@Tag("postgres")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresUnboundedInRegressionTest {

    private lateinit var baseUrl: String
    private lateinit var schema: String
    private lateinit var database: Database

    @BeforeEach
    fun setUp() {
        baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        schema = "maodou_p1srv07_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_p1srv07_[a-f0-9]{12}$")))
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        database = Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        initDatabase()
    }

    @AfterEach
    fun tearDown() {
        try {
            TransactionManager.closeAndUnregister(database)
        } catch (_: Exception) {
        }
        try {
            DriverManager.getConnection(baseUrl).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        } catch (_: Exception) {
        }
    }

    @Test
    fun `participant and conversation deletion over 65536 messages does not hit the bind limit`() {
        val chatId = "p1_chat_bulk"
        val userId = "p1_user_bulk"
        val otherUserId = "p1_user_other"
        val messageIds = (0 until 65_536).map { "p1_msg_$it" }
        transaction(database) {
            listOf(userId, otherUserId).forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@example.test"
                    it[passwordHash] = "hash-$id"
                }
            }
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "P1 bulk"
            }
            listOf(userId, otherUserId).forEach { id ->
                ChatParticipants.insert {
                    it[joinedAt] = System.currentTimeMillis()
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = id
                }
            }
            messageIds.withIndex().chunked(500).forEach { chunk ->
                MessagingV2Messages.batchInsert(chunk, shouldReturnGeneratedValues = false) { (index, id) ->
                    this[MessagingV2Messages.id] = id
                    this[MessagingV2Messages.conversationId] = chatId
                    this[MessagingV2Messages.senderUserId] = if (index % 2 == 0) userId else otherUserId
                    this[MessagingV2Messages.senderDeviceId] = 1
                    this[MessagingV2Messages.kind] = "DATA"
                    this[MessagingV2Messages.clientTimestamp] = index.toLong()
                    this[MessagingV2Messages.serverTimestamp] = index.toLong()
                    this[MessagingV2Messages.requestDigest] = "digest-$index"
                }
            }
            // 只给首尾几条挂子表数据：证明分批删除真的清到了每个 chunk 边界。
            listOf(messageIds.first(), messageIds[999], messageIds[1_000], messageIds.last()).forEach { messageId ->
                StarMessages.insert {
                    it[StarMessages.userId] = userId
                    it[StarMessages.messageId] = messageId
                    it[starredAt] = 1L
                }
                PinnedMessages.insert {
                    it[PinnedMessages.chatId] = chatId
                    it[PinnedMessages.messageId] = messageId
                    it[pinnedBy] = userId
                    it[pinnedAt] = 1L
                }
                ServiceMessageReactions.insert {
                    it[ServiceMessageReactions.messageId] = messageId
                    it[botUserId] = userId
                    it[emoji] = "👍"
                    it[reactedAt] = 1L
                }
                MessagingV2Envelopes.insert {
                    it[id] = "env_$messageId"
                    it[MessagingV2Envelopes.messageId] = messageId
                    it[recipientUserId] = userId
                    it[recipientDeviceId] = 1
                    it[ciphertextType] = "MESSAGE"
                    it[ciphertext] = "cipher"
                    it[serverTimestamp] = 1L
                }
            }
            StarMessages.insert {
                it[StarMessages.userId] = otherUserId
                it[StarMessages.messageId] = messageIds.first()
                it[starredAt] = 2L
            }

            deleteMessagingV2ParticipantStateInTx(chatId, userId)
            assertEquals(0L, countStarred(userId), "用户自己的星标应清除")
            assertEquals(1L, countStarred(otherUserId), "其他用户的星标不得被退群清理误删")
            assertEquals(0L, countReactions(userId), "用户自己的表情回应应清除")
            assertEquals(0L, countEnvelopes(userId), "用户自己的邮箱行应清除")
            assertEquals(4L, countPinned(chatId), "会话级置顶不属于单人状态，退群时保留")
            assertEquals(65_536L, MessagingV2Messages.selectAll().count())

            deleteMessagingV2ConversationInTx(chatId)
            assertEquals(0L, MessagingV2Messages.selectAll().count(), "全部消息应删除")
            assertEquals(0L, StarMessages.selectAll().count())
            assertEquals(0L, PinnedMessages.selectAll().count())
            assertEquals(0L, ServiceMessageReactions.selectAll().count())
            assertEquals(0L, MessagingV2Envelopes.selectAll().count())
        }
    }

    @Test
    fun `starred messages excludes secret chats without materializing every secret chat id`() = runBlocking {
        val userId = "p1_star_user"
        val senderId = "p1_star_sender"
        val normalChatId = "p1_star_normal"
        val secretChatId = "p1_star_secret"
        val now = System.currentTimeMillis()
        transaction(database) {
            listOf(userId, senderId).forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@example.test"
                    it[passwordHash] = "hash-$id"
                }
            }
            listOf(normalChatId to "GROUP", secretChatId to "SECRET").forEach { (chatId, type) ->
                Chats.insert {
                    it[Chats.id] = chatId
                    it[chatType] = type
                    it[groupName] = chatId
                }
                ChatParticipants.insert {
                    it[joinedAt] = System.currentTimeMillis()
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = userId
                }
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = "msg_$chatId"
                    it[conversationId] = chatId
                    it[senderUserId] = senderId
                    it[senderDeviceId] = 1
                    it[kind] = "DATA"
                    it[clientTimestamp] = now
                    it[serverTimestamp] = now
                    it[requestDigest] = "digest-$chatId"
                }
                StarMessages.insert {
                    it[StarMessages.userId] = userId
                    it[StarMessages.messageId] = "msg_$chatId"
                    it[starredAt] = now
                }
            }
            (0 until 65_535).map { "p1_secret_chat_$it" }.chunked(500).forEach { chunk ->
                Chats.batchInsert(chunk, shouldReturnGeneratedValues = false) { id ->
                    this[Chats.id] = id
                    this[Chats.chatType] = "SECRET"
                }
            }
        }

        val starred = StarMessageRepository().getStarredMessages(userId)
        assertEquals(listOf("msg_$normalChatId"), starred.map { it.messageId }, "SECRET 会话的星标必须排除")
    }

    @Test
    fun `tag user search applies sql limit without materializing all matching user ids`() = runBlocking {
        val tagId = "p1_tag_bulk"
        val userIds = (0 until 65_536).map { "p1_tag_user_$it" }
        transaction(database) {
            UserTags.insert {
                it[UserTags.id] = tagId
                it[name] = "bulk tag"
                it[createdAt] = 1L
                it[updatedAt] = 1L
            }
            userIds.chunked(500).forEach { chunk ->
                Users.batchInsert(chunk, shouldReturnGeneratedValues = false) { id ->
                    this[Users.id] = id
                    this[Users.name] = "bulk-user-$id"
                    this[Users.email] = "$id@example.test"
                    this[Users.passwordHash] = "hash"
                }
                UserTagAssignments.batchInsert(chunk, shouldReturnGeneratedValues = false) { id ->
                    this[UserTagAssignments.tagId] = tagId
                    this[UserTagAssignments.userId] = id
                    this[UserTagAssignments.createdAt] = 1L
                }
            }
        }

        val page = UserTagRepository().listUsersByTag(tagId, "bulk-user", 25, 0)
        assertEquals(25, page.size, "SQL LIMIT 必须生效")
        assertTrue(page.all { it.userId.startsWith("p1_tag_user_") })
    }

    @Test
    fun `delete functions cross injected chunk boundaries without leaving rows`() {
        val chatId = "p1_chunk_chat"
        val userId = "p1_chunk_user"
        val messageIds = (0 until 5).map { "p1_chunk_msg_$it" }
        transaction(database) {
            Users.insert {
                it[Users.id] = userId
                it[Users.name] = userId
                it[Users.email] = "$userId@example.test"
                it[passwordHash] = "hash"
            }
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = userId
            }
            messageIds.forEachIndexed { index, messageId ->
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = messageId
                    it[conversationId] = chatId
                    it[senderUserId] = userId
                    it[senderDeviceId] = 1
                    it[kind] = "DATA"
                    it[clientTimestamp] = index.toLong()
                    it[serverTimestamp] = index.toLong()
                    it[requestDigest] = "digest-$index"
                }
                StarMessages.insert {
                    it[StarMessages.userId] = userId
                    it[StarMessages.messageId] = messageId
                    it[starredAt] = 1L
                }
                PinnedMessages.insert {
                    it[PinnedMessages.chatId] = chatId
                    it[PinnedMessages.messageId] = messageId
                    it[pinnedBy] = userId
                    it[pinnedAt] = 1L
                }
                ServiceMessageReactions.insert {
                    it[ServiceMessageReactions.messageId] = messageId
                    it[botUserId] = userId
                    it[emoji] = "👍"
                    it[reactedAt] = 1L
                }
                MessagingV2Envelopes.insert {
                    it[id] = "chunk_env_$messageId"
                    it[MessagingV2Envelopes.messageId] = messageId
                    it[recipientUserId] = userId
                    it[recipientDeviceId] = 1
                    it[ciphertextType] = "MESSAGE"
                    it[ciphertext] = "cipher"
                    it[serverTimestamp] = 1L
                }
            }

            deleteMessagingV2ParticipantStateInTx(chatId, userId, chunkSize = 2)
            assertEquals(0L, countStarred(userId))
            assertEquals(0L, countReactions(userId))
            assertEquals(0L, countEnvelopes(userId))
            assertEquals(5L, countPinned(chatId), "置顶是会话级数据，退群不删")
            assertEquals(5L, MessagingV2Messages.selectAll().count())

            deleteMessagingV2ConversationInTx(chatId, chunkSize = 2)
            assertEquals(0L, MessagingV2Messages.selectAll().count())
            assertEquals(0L, PinnedMessages.selectAll().count())
        }
    }

    private fun countStarred(userId: String): Long = transaction(database) {
        StarMessages.selectAll().where { StarMessages.userId eq userId }.count()
    }

    private fun countReactions(userId: String): Long = transaction(database) {
        ServiceMessageReactions.selectAll().where { ServiceMessageReactions.botUserId eq userId }.count()
    }

    private fun countEnvelopes(userId: String): Long = transaction(database) {
        MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.recipientUserId eq userId }.count()
    }

    private fun countPinned(chatId: String): Long = transaction(database) {
        PinnedMessages.selectAll().where { PinnedMessages.chatId eq chatId }.count()
    }
}
