package com.maodouchat.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.CommentLikes
import com.maodouchat.server.db.DirectChatPairs
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.SecretChatPairs
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.delete
import com.maodouchat.server.repository.deleteAccount
import com.maodouchat.server.service.ProfileService
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 注销/删号的外键有序性与 PII/凭据清理。
 *
 * 这些行为必须在真实 PostgreSQL 上验证：H2 对部分外键删除错误更宽松，
 * 无法证明生产路径不会 500。每个用例使用独立 schema，避免共享测试库串数据。
 */
@Tag("postgres")
class PostgresAccountDeactivationP0Test {

    private fun newScopedDatabase() {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        val schema = "maodou_p006_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_p006_[a-f0-9]{12}$")))
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        initDatabase()
    }

    private fun passwordHash(password: String): String =
        BCrypt.withDefaults().hashToString(4, password.toCharArray())

    private fun insertUser(id: String, email: String, password: String) = transaction {
        Users.insert {
            it[Users.id] = id
            it[Users.name] = id
            it[Users.email] = email
            it[passwordHash] = passwordHash(password)
            it[Users.status] = "在线"
        }
    }

    @Test
    fun `deactivation deletes comment likes before the deleted users comments`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        val now = System.currentTimeMillis()
        transaction {
            insertUser("u_del", "p006-comment-del@example.test", password)
            insertUser("u_other", "p006-comment-other@example.test", password)
            Posts.insert {
                it[Posts.id] = "post_1"
                it[authorId] = "u_other"
                it[content] = "post"
                it[createdAt] = now
            }
            PostComments.insert {
                it[PostComments.id] = "comment_1"
                it[PostComments.postId] = "post_1"
                it[PostComments.authorId] = "u_del"
                it[PostComments.content] = "comment"
                it[PostComments.createdAt] = now
            }
            CommentLikes.insert {
                it[CommentLikes.commentId] = "comment_1"
                it[CommentLikes.userId] = "u_other"
                it[CommentLikes.createdAt] = now
            }
        }

        val deleted = runCatching {
            UserRepository().deleteAccount("u_del", password)
        }
        assertTrue(
            deleted.isSuccess,
            "注销不能因 comment_likes -> post_comments 外键失败：${deleted.exceptionOrNull()}",
        )
        assertEquals(1, deleted.getOrNull()?.deletedAt?.let { 1 } ?: 0, "注销应返回结果")
        transaction {
            assertEquals(0L, CommentLikes.selectAll().where { CommentLikes.commentId eq "comment_1" }.count())
            assertEquals(0L, PostComments.selectAll().where { PostComments.id eq "comment_1" }.count())
        }
    }

    @Test
    fun `deactivation scrubs username and totp and hides the tombstone from username lookup`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        val username = "old_handle"
        transaction {
            insertUser("u_del", "p006-pii-del@example.test", password)
            Users.update({ Users.id eq "u_del" }) {
                it[Users.username] = username
                it[Users.totpSecret] = "JBSWY3DPEHPK3PXP"
                it[Users.totpEnabled] = true
                it[Users.totpBackupCodes] = "hash1,hash2"
            }
        }

        UserRepository().deleteAccount("u_del", password)

        transaction {
            val row = Users.selectAll().where { Users.id eq "u_del" }.first()
            assertNull(row[Users.username], "注销后 username 必须清空")
            assertNull(row[Users.totpSecret], "注销后 totpSecret 必须清空")
            assertNull(row[Users.totpBackupCodes], "注销后 totpBackupCodes 必须清空")
            assertEquals(false, row[Users.totpEnabled], "注销后 totpEnabled 必须关闭")
        }
        assertNull(
            ProfileService().findByUsername(username),
            "已注销账号不能继续通过 @username 被查到",
        )
    }

    @Test
    fun `deleting a bot removes its webhook outbox and direct pair rows`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        val now = System.currentTimeMillis()
        transaction {
            insertUser("u_owner", "p006-bot-owner@example.test", password)
            insertUser("bot_1", "p006-bot@example.test", password)
            BotApps.insert {
                it[BotApps.id] = "bot_1"
                it[BotApps.ownerUserId] = "u_owner"
                it[BotApps.name] = "Bot"
                it[BotApps.username] = "p006_bot"
                it[BotApps.tokenHash] = "x".repeat(64)
                it[BotApps.tokenPrefix] = "p006bot"
                it[createdAt] = now
                it[updatedAt] = now
            }
            Chats.insert {
                it[Chats.id] = "chat_bot"
                it[Chats.isGroup] = false
                it[Chats.chatType] = "DIRECT"
            }
            ChatParticipants.insert {
                it[chatId] = "chat_bot"
                it[userId] = "u_owner"
                it[role] = "MEMBER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[chatId] = "chat_bot"
                it[userId] = "bot_1"
                it[role] = "MEMBER"
                it[joinedAt] = now
            }
            DirectChatPairs.insert {
                it[pairKey] = "bot_1:u_owner"
                it[chatId] = "chat_bot"
                it[createdAt] = now
            }
            SecretChatPairs.insert {
                it[pairKey] = "bot_1:u_owner:secret"
                it[chatId] = "chat_bot"
                it[createdAt] = now
            }
            BotWebhookOutbox.insert {
                it[BotWebhookOutbox.id] = "webhook_1"
                it[botId] = "bot_1"
                it[url] = "https://example.test/hook"
                it[tokenHash] = "x".repeat(64)
                it[body] = "{}"
                it[ts] = now
                it[createdAt] = now
                it[updatedAt] = now
            }
        }

        assertTrue(BotRepository.delete("bot_1", "u_owner"), "bot 删除应成功")

        transaction {
            assertEquals(0L, BotWebhookOutbox.selectAll().where { BotWebhookOutbox.botId eq "bot_1" }.count())
            assertEquals(0L, DirectChatPairs.selectAll().where { DirectChatPairs.chatId eq "chat_bot" }.count())
            assertEquals(0L, SecretChatPairs.selectAll().where { SecretChatPairs.chatId eq "chat_bot" }.count())
        }
    }

    @Test
    fun `last member deactivation removes pending invitations before the empty group`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        val now = System.currentTimeMillis()
        transaction {
            insertUser("u_owner", "p006-group-owner@example.test", password)
            insertUser("u_invitee", "p006-group-invitee@example.test", password)
            Chats.insert {
                it[Chats.id] = "group_1"
                it[Chats.isGroup] = true
                it[Chats.chatType] = "GROUP"
                it[Chats.groupName] = "Only owner"
            }
            ChatParticipants.insert {
                it[chatId] = "group_1"
                it[userId] = "u_owner"
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "inv_1"
                it[GroupInvitations.chatId] = "group_1"
                it[GroupInvitations.userId] = "u_invitee"
                it[inviterId] = "u_owner"
                it[status] = "PENDING"
                it[createdAt] = now
                it[updatedAt] = now
            }
        }

        UserRepository().deleteAccount("u_owner", password)

        transaction {
            assertEquals(0L, GroupInvitations.selectAll().where { GroupInvitations.chatId eq "group_1" }.count())
            assertEquals(0L, Chats.selectAll().where { Chats.id eq "group_1" }.count())
            assertEquals(
                1L,
                Users.selectAll().where { Users.id eq "u_invitee" }.count(),
                "被邀请人不能被误删",
            )
        }
    }
}
