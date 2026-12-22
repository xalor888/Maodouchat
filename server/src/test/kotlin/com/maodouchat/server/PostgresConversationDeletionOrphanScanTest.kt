package com.maodouchat.server

import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.ChatUserSettings
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.DirectChatPairs
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.GroupCheckins
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.SecretChatPairs
import com.maodouchat.server.db.ServiceMessages
import com.maodouchat.server.db.StarMessages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.ConversationStateDeletion
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 删会话之后，按数据库里的外键清单逐个断言没有孤儿行。
 *
 * 不写死「应该删哪些表」：子表清单一变（新增 FK 但忘了加清理）测试就会自己发现。
 * 这里先给每个 chat 作用域的表都放一行，再走真实删除路径，
 * 最后从 `information_schema` 读出所有引用 `chats.id` 的外键，逐表计数必须为 0。
 */
@Tag("postgres")
class PostgresConversationDeletionOrphanScanTest {

    private fun newScopedDatabase(): String {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        val schema = "maodou_or_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_or_[a-f0-9]{12}$")))
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        val scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        return schema
    }

    private fun countRows(sql: String): Long = transaction {
        TransactionManager.current().exec(sql) { rs ->
            rs.next()
            rs.getLong(1)
        } ?: 0L
    }

    /** (子表, 外键列)，直接来自 `information_schema`，不依赖代码里的清理列表。 */
    private fun chatReferencingColumns(): List<Pair<String, String>> = transaction {
        TransactionManager.current().exec(
            """
            SELECT tc.table_name, kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON kcu.constraint_name = tc.constraint_name
             AND kcu.constraint_schema = tc.constraint_schema
            JOIN information_schema.constraint_column_usage ccu
              ON ccu.constraint_name = tc.constraint_name
             AND ccu.constraint_schema = tc.constraint_schema
            WHERE tc.constraint_type = 'FOREIGN KEY'
              AND tc.constraint_schema = CURRENT_SCHEMA
              AND ccu.table_schema = CURRENT_SCHEMA
              AND ccu.table_name = 'chats'
            ORDER BY tc.table_name, kcu.column_name
            """.trimIndent(),
        ) { rs ->
            buildList {
                while (rs.next()) add(rs.getString(1) to rs.getString(2))
            }
        }.orEmpty()
    }

    @Test
    fun `deleting a conversation leaves no row in any table that references chats`() {
        newScopedDatabase()
        initDatabase()

        val chatId = "chat_orphan_scan"
        val now = System.currentTimeMillis()
        transaction {
            listOf("u_o1", "u_o2").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@orphan.test"
                    it[passwordHash] = "hash-$id"
                    it[Users.status] = "在线"
                }
            }
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Orphan Scan"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[ChatParticipants.chatId] = chatId
                it[userId] = "u_o1"
                it[role] = "OWNER"
            }
            ChatUserSettings.insert {
                it[ChatUserSettings.chatId] = chatId
                it[userId] = "u_o1"
                it[updatedAt] = now
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "inv_scan"
                it[GroupInvitations.chatId] = chatId
                it[GroupInvitations.userId] = "u_o2"
                it[inviterId] = "u_o1"
                it[status] = "PENDING"
            }
            GroupAuditLogs.insert {
                it[GroupAuditLogs.id] = "gal_scan"
                it[GroupAuditLogs.chatId] = chatId
                it[actorId] = "u_o1"
                it[action] = "MEMBER_JOINED"
                it[createdAt] = now
            }
            EncryptedAttachments.insert {
                it[id] = "att_scan"
                it[EncryptedAttachments.chatId] = chatId
                it[uploaderId] = "u_o1"
                it[cipherSha256] = "b".repeat(64)
                it[cipherSize] = 128L
                it[uploadedBytes] = 128L
                it[status] = "COMMITTED"
                it[createdAt] = now
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = chatId
                it[userId] = "u_o1"
                it[checkinDate] = "2026-12-08"
                it[streak] = 1
                it[totalCount] = 1
                it[checkedAt] = now
            }
            BotCommandLogs.insert {
                it[id] = "bcl_scan"
                it[botId] = "bot_scan"
                it[BotCommandLogs.chatId] = chatId
                it[userId] = "u_o1"
                it[command] = "/scan"
                it[createdAt] = now
            }
            DirectChatPairs.insert {
                it[pairKey] = "u_o1:u_o2"
                it[DirectChatPairs.chatId] = chatId
                it[createdAt] = now
            }
            SecretChatPairs.insert {
                it[pairKey] = "u_o1:u_o2"
                it[SecretChatPairs.chatId] = chatId
                it[createdAt] = now
            }
            insertMessagingV2MessageFixture("msg_scan", chatId, "u_o1", now)
            MessagingV2Envelopes.insert {
                it[id] = "env_scan"
                it[messageId] = "msg_scan"
                it[recipientUserId] = "u_o2"
                it[recipientDeviceId] = 1
                it[ciphertextType] = "MESSAGE"
                it[ciphertext] = "cipher"
                it[serverTimestamp] = now
            }
            PinnedMessages.insert {
                it[PinnedMessages.chatId] = chatId
                it[messageId] = "msg_scan"
                it[pinnedBy] = "u_o1"
                it[pinnedAt] = now
            }
            StarMessages.insert {
                it[userId] = "u_o2"
                it[messageId] = "msg_scan"
                it[starredAt] = now
            }
            ServiceMessages.insert {
                it[id] = "svc_scan"
                it[ServiceMessages.chatId] = chatId
                it[senderId] = "u_o1"
                it[content] = "系统消息"
                it[type] = "TEXT"
                it[timestamp] = now
            }
        }

        // 正对照：外键清单必须非空，且包含我们刚灌过数据的表（否则「0 行残留」毫无意义）。
        val referenced = chatReferencingColumns()
        assertTrue(referenced.isNotEmpty(), "information_schema 应当能读出引用 chats 的外键")
        val tables = referenced.map { it.first }.toSet()
        listOf("chat_participants", "group_invitations", "encrypted_attachments", "pinned_messages")
            .forEach { assertTrue(it in tables, "外键清单缺少 $it：正对照失败，测试没有真的覆盖到") }

        transaction { ConversationStateDeletion.deleteConversation(chatId) }

        assertEquals(0L, countRows("SELECT COUNT(*) FROM chats WHERE id = '$chatId'"), "会话本身必须删除")
        referenced.forEach { (table, column) ->
            assertEquals(
                0L,
                countRows("SELECT COUNT(*) FROM \"$table\" WHERE \"$column\" = '$chatId'"),
                "$table.$column 残留了已删除会话的孤儿行",
            )
        }
    }
}
