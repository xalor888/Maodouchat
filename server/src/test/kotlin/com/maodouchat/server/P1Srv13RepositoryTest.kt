package com.maodouchat.server

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.LocalRealtimeBus
import com.maodouchat.server.plugins.RealtimeBus
import com.maodouchat.server.plugins.TypingPayload
import com.maodouchat.server.plugins.TypingService
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.applyBulkDisableTotp
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.repository.disableTotp
import com.maodouchat.server.repository.updateReportStatus
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isSecretTypingBlockEnabled
import com.maodouchat.server.service.isTypingIndicatorsEnabled
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/**
 * P1-SRV-13（S5 C-16）Repository 级测试。
 *
 * 每条用例在修复前会失败（RED），修复后通过（GREEN）：
 * 4. TypingService 漏开关/密聊/禁言 → 开关关闭/密聊开启禁打字/禁言时不发打字指示
 * 5. ReportModeration 无 forUpdate → 已处置举报不可被覆写状态
 * 6. AdminReportActionRoutes 漏广播 → 审核删动态后动态被删除（广播间接验证）
 * 7b. UserBulkTotp / UserModeratorAdmin 漏清备份码 → disableTotp 后 totpBackupCodes 为 null
 */
class P1Srv13RepositoryTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun setupDb() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:p1srv13repo-${AtomicInteger().incrementAndGet()}-${kotlin.random.Random.nextInt(1_000_000)};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("MASTER_ADMINS", "u1")
        Database.connect(System.getProperty("DATABASE_URL"), driver = "org.h2.Driver")
        initDatabase()
        UserRepository().createDefaultUsers()
    }

    /** 记录 publish 调用的假 RealtimeBus。 */
    private class RecordingBus : RealtimeBus {
        val published = mutableListOf<Pair<String, String>>()
        override suspend fun publish(userId: String, message: String) {
            published.add(userId to message)
        }
    }

    // ─── 修复 4：TypingService 漏开关/密聊/禁言 ───────────────────

    @Test
    fun `typing service does not fanout when typing indicators disabled`() = runBlocking {
        setupDb()
        RuntimeConfigService.set(RuntimeConfigService.KEY_TYPING_INDICATORS_ENABLED, "false", "u1")
        assertFalse(RuntimeConfigService.isTypingIndicatorsEnabled(), "前置条件：打字指示开关应关闭")

        createGroupChat("typing-chat", "u1", "u2")
        val bus = RecordingBus()
        LocalRealtimeBus.useBackend(bus)
        try {
            TypingService.fanout(
                senderId = "u1",
                payload = TypingPayload("u1", "typing-chat", true),
                json = json,
                userRepo = UserRepository(),
                participantRepository = ConversationParticipantRepository(),
            )
            assertEquals(0, bus.published.size, "开关关闭时不得发送打字指示")
        } finally {
            LocalRealtimeBus.useBackend(null)
        }
    }

    @Test
    fun `typing service does not fanout in secret chat when block enabled`() = runBlocking {
        setupDb()
        RuntimeConfigService.set(RuntimeConfigService.KEY_TYPING_INDICATORS_ENABLED, "true", "u1")
        RuntimeConfigService.set(RuntimeConfigService.KEY_SECRET_TYPING_BLOCK_ENABLED, "true", "u1")
        assertTrue(RuntimeConfigService.isTypingIndicatorsEnabled())
        assertTrue(RuntimeConfigService.isSecretTypingBlockEnabled(), "前置条件：密聊禁打字应开启")

        createSecretChat("secret-chat", "u1", "u2")
        val bus = RecordingBus()
        LocalRealtimeBus.useBackend(bus)
        try {
            TypingService.fanout(
                senderId = "u1",
                payload = TypingPayload("u1", "secret-chat", true),
                json = json,
                userRepo = UserRepository(),
                participantRepository = ConversationParticipantRepository(),
            )
            assertEquals(0, bus.published.size, "密聊开启禁打字时不得发送打字指示")
        } finally {
            LocalRealtimeBus.useBackend(null)
        }
    }

    @Test
    fun `typing service does not fanout when sender is muted`() = runBlocking {
        setupDb()
        RuntimeConfigService.set(RuntimeConfigService.KEY_TYPING_INDICATORS_ENABLED, "true", "u1")

        // u1 作为普通成员（群主豁免禁言，不能用 OWNER 验证）
        createGroupChat("mute-chat", "u2", "u1")
        // 将 u1 禁言
        transaction {
            ChatParticipants.update({
                (ChatParticipants.chatId eq "mute-chat") and (ChatParticipants.userId eq "u1")
            }) { it[ChatParticipants.mutedUntil] = System.currentTimeMillis() + 3_600_000L }
        }

        val bus = RecordingBus()
        LocalRealtimeBus.useBackend(bus)
        try {
            TypingService.fanout(
                senderId = "u1",
                payload = TypingPayload("u1", "mute-chat", true),
                json = json,
                userRepo = UserRepository(),
                participantRepository = ConversationParticipantRepository(),
            )
            assertEquals(0, bus.published.size, "被禁言用户不得发送打字指示")
        } finally {
            LocalRealtimeBus.useBackend(null)
        }
    }

    // ─── 修复 5：ReportModeration 无 forUpdate ────────────────────

    @Test
    fun `update report status cannot overwrite already actioned report`() = runBlocking {
        setupDb()
        transaction {
            Reports.insert {
                it[Reports.id] = "report-actioned"
                it[Reports.reporterId] = "u2"
                it[Reports.targetType] = "POST"
                it[Reports.targetId] = "post-1"
                it[Reports.reason] = "spam"
                it[Reports.status] = "RESOLVED"
                it[Reports.actionTaken] = "DELETE_CONTENT"
                it[Reports.actionAt] = System.currentTimeMillis()
                it[Reports.createdAt] = System.currentTimeMillis()
                it[Reports.resolvedAt] = System.currentTimeMillis()
            }
        }

        val result = ReportWorkflow().updateReportStatus(
            reportId = "report-actioned",
            reviewerId = "u1",
            status = "REJECTED",
            resolutionNote = null,
        )
        assertIs<com.maodouchat.server.repository.UpdateResult.Failure>(result, "已处置的举报不能被覆写状态")
    }

    // ─── 修复 7b：UserBulkTotp / UserModeratorAdmin 漏清备份码 ────

    @Test
    fun `apply bulk disable totp clears backup codes`() = runBlocking {
        setupDb()
        val backupCodes = "code1:hash,code2:hash"
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.totpSecret] = "secret"
                it[Users.totpEnabled] = true
                it[Users.totpBackupCodes] = backupCodes
            }
        }

        val result = UserRepository().applyBulkDisableTotp("u1", listOf("u3"))
        assertTrue("u3" in result.updated, "u3 应被更新")
        transaction {
            val row = Users.selectAll().where { Users.id eq "u3" }.single()
            assertNull(row[Users.totpBackupCodes], "关闭 TOTP 后备份恢复码必须被清空")
            assertFalse(row[Users.totpEnabled], "关闭 TOTP 后 totpEnabled 必须为 false")
            assertNull(row[Users.totpSecret], "关闭 TOTP 后 totpSecret 必须为 null")
        }
    }

    @Test
    fun `disable totp clears backup codes`() = runBlocking {
        setupDb()
        val backupCodes = "code1:hash,code2:hash"
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.totpSecret] = "secret"
                it[Users.totpEnabled] = true
                it[Users.totpBackupCodes] = backupCodes
            }
        }

        val result = UserRepository().disableTotp("u1", "u3")
        assertTrue(result, "disableTotp 应返回 true")
        transaction {
            val row = Users.selectAll().where { Users.id eq "u3" }.single()
            assertNull(row[Users.totpBackupCodes], "关闭 TOTP 后备份恢复码必须被清空")
            assertFalse(row[Users.totpEnabled], "关闭 TOTP 后 totpEnabled 必须为 false")
            assertNull(row[Users.totpSecret], "关闭 TOTP 后 totpSecret 必须为 null")
        }
    }

    // ─── 辅助：创建群聊/密聊 ───────────────────────────────────────

    private fun createGroupChat(chatId: String, ownerId: String, memberId: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "test group"
                it[memberRevision] = 1L
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = ownerId
                it[ChatParticipants.role] = "OWNER"
                it[ChatParticipants.joinedAt] = 1L
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = memberId
                it[ChatParticipants.role] = "MEMBER"
                it[ChatParticipants.joinedAt] = 1L
            }
        }
    }

    private fun createSecretChat(chatId: String, ownerId: String, memberId: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = false
                it[chatType] = "SECRET"
                it[memberRevision] = 1L
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = ownerId
                it[ChatParticipants.role] = "OWNER"
                it[ChatParticipants.joinedAt] = 1L
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = memberId
                it[ChatParticipants.role] = "MEMBER"
                it[ChatParticipants.joinedAt] = 1L
            }
        }
    }
}
