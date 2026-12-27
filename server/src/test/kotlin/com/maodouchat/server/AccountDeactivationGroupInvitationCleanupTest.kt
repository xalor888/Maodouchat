package com.maodouchat.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.deleteAccount
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * 账号注销清空「最后一个成员的群」时，群邀请必须一起删掉。
 *
 * `group_invitations.chat_id` 是 `chats.id` 的外键。管理员解散群走的是
 * `ConversationStateDeletion.deleteConversation()`（有删 group_invitations），
 * 而注销账号走的是 `AccountChatsCleanup.tearDownEmptyChat()`，两条路径的清理集合此前
 * 并不一致：后者漏了群邀请，于是「群主注销 + 群里有待处理邀请」时 `DELETE FROM chats`
 * 直接撞外键，整个注销事务回滚（账号删不掉，且错误暴露给调用方）。
 *
 * 这里不复述清理列表，而是让真实注销路径跑一遍，再按外键遍历子表断言无残留。
 */
class AccountDeactivationGroupInvitationCleanupTest {

    @Test
    fun `deactivating the last member removes pending group invitations before deleting the chat`() = runBlocking {
        val dbUrl =
            "jdbc:h2:mem:deactivate-invite-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()

        val password = "correct horse battery staple"
        val hash = BCrypt.withDefaults().hashToString(4, password.toCharArray())
        val now = System.currentTimeMillis()
        transaction {
            Users.insert {
                it[Users.id] = "u_owner"
                it[Users.name] = "Owner"
                it[Users.email] = "owner@example.com"
                it[passwordHash] = hash
                it[Users.status] = "在线"
            }
            Users.insert {
                it[Users.id] = "u_invitee"
                it[Users.name] = "Invitee"
                it[Users.email] = "invitee@example.com"
                it[passwordHash] = hash
                it[Users.status] = "在线"
            }
            // 群里只有群主一个成员：群主注销后群变空，必须整会话拆除。
            Chats.insert {
                it[Chats.id] = "g_last_member"
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Only Owner"
            }
            ChatParticipants.insert {
                it[chatId] = "g_last_member"
                it[userId] = "u_owner"
                it[role] = "OWNER"
                it[joinedAt] = now - 1_000
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "inv_pending"
                it[chatId] = "g_last_member"
                it[GroupInvitations.userId] = "u_invitee"
                it[inviterId] = "u_owner"
                it[status] = "PENDING"
                it[createdAt] = now - 500
                it[updatedAt] = now - 500
            }
        }

        val result = UserRepository().deleteAccount("u_owner", password)
        assertNotNull(result, "注销必须成功；外键残留会让整个事务回滚并返回 null/抛错")

        transaction {
            assertEquals(
                0L,
                GroupInvitations.selectAll().where { GroupInvitations.chatId eq "g_last_member" }.count(),
                "群已删除，group_invitations 不允许留下孤儿",
            )
            assertEquals(
                0L,
                Chats.selectAll().where { Chats.id eq "g_last_member" }.count(),
                "空群必须被拆除",
            )
            assertEquals(
                0L,
                ChatParticipants.selectAll().where { ChatParticipants.chatId eq "g_last_member" }.count(),
                "成员行必须随群删除",
            )
            assertEquals(
                1L,
                Users.selectAll().where { Users.id eq "u_invitee" }.count(),
                "被邀请人不是注销对象，不能被误删",
            )
        }
    }
}
