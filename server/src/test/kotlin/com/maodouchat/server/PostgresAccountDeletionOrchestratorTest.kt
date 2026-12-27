package com.maodouchat.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.AccountDeletionJobs
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.GroupMediaReferenceRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.deleteAccount
import com.maodouchat.server.service.AccountDeletionCleanupAlreadyRunning
import com.maodouchat.server.service.AccountDeletionCleanupCompleted
import com.maodouchat.server.service.AccountDeletionCleanupRetryScheduled
import com.maodouchat.server.service.AccountDeletionOrchestrator
import com.maodouchat.server.service.SessionService
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 注销可重试编排器（B02）：账号注销的 DB 事务必须与「待清理作业」同事务落库，
 * 提交后的磁盘/会话/广播清理在失败或进程崩溃后仍可重试、可恢复。
 *
 * 这些行为必须在真实 PostgreSQL 上验证：作业行与注销行必须同一事务提交，
 * H2 无法证明外键/事务语义与生产一致。
 */
@Tag("postgres")
class PostgresAccountDeletionOrchestratorTest {

    private var scopedUrl: String = ""

    private fun newScopedDatabase() {
        val baseUrl = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(baseUrl.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        val schema = "maodou_deljob_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        require(schema.matches(Regex("^maodou_deljob_[a-f0-9]{12}$")))
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        scopedUrl = baseUrl + if ('?' in baseUrl) "&currentSchema=$schema" else "?currentSchema=$schema"
        Database.connect(scopedUrl, driver = "org.postgresql.Driver")
        initDatabase()
    }

    private fun querySingle(sql: String): String? =
        DriverManager.getConnection(scopedUrl).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        }

    private fun insertUser(id: String, email: String, password: String) {
        val hash = BCrypt.withDefaults().hashToString(4, password.toCharArray())
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = email
                it[passwordHash] = hash
                it[Users.status] = "在线"
            }
        }
    }

    private fun insertGroupWithMember(chatId: String, memberId: String, ownerId: String) {
        val now = System.currentTimeMillis()
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[isGroup] = true
                it[chatType] = "GROUP"
                it[groupName] = "Deletion cleanup group"
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[userId] = ownerId
                it[role] = "OWNER"
                it[joinedAt] = now
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[userId] = memberId
                it[role] = "MEMBER"
                it[joinedAt] = now
            }
        }
    }

    private fun newOrchestrator(
        clock: () -> Long,
        disconnectSessions: suspend (String, String) -> Unit = { _, _ -> },
        broadcastGroupRevision: suspend (String, String, List<String>) -> Unit = { _, _, _ -> },
    ): AccountDeletionOrchestrator = AccountDeletionOrchestrator(
        sessionService = SessionService(),
        encryptedAttachmentRepo = EncryptedAttachmentRepository(),
        postRepo = PostRepository(),
        groupMediaReferenceRepo = GroupMediaReferenceRepository(),
        disconnectSessions = disconnectSessions,
        broadcastGroupRevision = broadcastGroupRevision,
        clock = clock,
        backoffMs = { 1_000L },
    )

    @Test
    fun `deactivation persists a retryable cleanup job atomically with the tombstone`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        insertUser("u_del", "deljob-persist@example.test", password)

        val result = UserRepository().deleteAccount("u_del", password)
        assertNotNull(result, "注销应成功返回结果")

        val tableCount = querySingle(
            "SELECT COUNT(*) FROM information_schema.tables " +
                "WHERE table_schema = CURRENT_SCHEMA AND LOWER(table_name) = 'account_deletion_jobs'"
        )
        assertEquals(
            "1",
            tableCount,
            "注销必须持久化可重试清理作业（account_deletion_jobs 表缺失，提交后清理仍是一次性顺序执行）",
        )
        assertEquals(
            "pending",
            querySingle("SELECT status FROM account_deletion_jobs WHERE user_id = 'u_del'"),
            "注销提交后应留下待执行/可重试的清理作业",
        )
        assertEquals(
            "0",
            querySingle("SELECT attempts FROM account_deletion_jobs WHERE user_id = 'u_del'"),
            "新作业 attempts 必须从 0 开始",
        )
    }

    @Test
    fun `wrong password does not leave a cleanup job behind`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        insertUser("u_del", "deljob-wrongpw@example.test", password)

        val result = UserRepository().deleteAccount("u_del", "wrong password")
        assertNull(result, "错误密码不得注销")

        assertEquals(
            "0",
            querySingle("SELECT COUNT(*) FROM account_deletion_jobs WHERE user_id = 'u_del'"),
            "注销事务未提交时不得留下清理作业",
        )
    }

    @Test
    fun `failed cleanup step is isolated, recorded for retry, and retried to completion`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        insertUser("u_del", "deljob-retry@example.test", password)
        insertUser("u_other", "deljob-other@example.test", password)
        insertGroupWithMember("g_del", memberId = "u_other", ownerId = "u_del")

        assertNotNull(UserRepository().deleteAccount("u_del", password))

        var fakeNow = System.currentTimeMillis() + 1_000L
        var failDisconnect = true
        val broadcasts = mutableListOf<Pair<String, List<String>>>()
        val orchestrator = newOrchestrator(
            clock = { fakeNow },
            disconnectSessions = { _, _ -> if (failDisconnect) throw IllegalStateException("ws down") },
            broadcastGroupRevision = { _, chatId, recipients -> broadcasts += chatId to recipients },
        )

        val first = orchestrator.run("u_del")
        assertIs<AccountDeletionCleanupRetryScheduled>(first, "断连步骤失败应排期重试")
        assertEquals(1, first.attempts)
        assertTrue(first.error.contains("disconnectSessions"), "last_error 应记录失败步骤：${first.error}")
        assertEquals(fakeNow + 1_000L, first.nextAttemptAt)

        val row = transaction {
            AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.first()
        }
        assertEquals("pending", row[AccountDeletionJobs.status], "失败后必须回到 pending 供重试")
        assertEquals(1, row[AccountDeletionJobs.attempts])
        assertTrue(row[AccountDeletionJobs.lastError].orEmpty().contains("disconnectSessions"))
        assertEquals(fakeNow + 1_000L, row[AccountDeletionJobs.nextAttemptAt])

        // 失败步骤之后的清理步骤仍必须执行（单步失败不能中断整条链）。
        assertEquals(
            listOf("g_del" to listOf("u_other")),
            broadcasts,
            "断连失败后，后续群变更广播步骤仍应执行",
        )

        // 退避窗口未到：不得重复执行。
        val early = orchestrator.run("u_del")
        assertIs<AccountDeletionCleanupAlreadyRunning>(early, "未到 next_attempt_at 不应重跑")

        // 退避窗口已到且故障恢复：重试收敛到 done。
        failDisconnect = false
        fakeNow += 2_000L
        val second = orchestrator.run("u_del")
        assertIs<AccountDeletionCleanupCompleted>(second, "故障恢复后重试应完成清理")

        val done = transaction {
            AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.first()
        }
        assertEquals("done", done[AccountDeletionJobs.status])
        assertNull(done[AccountDeletionJobs.lastError], "完成后应清掉 last_error")
    }

    @Test
    fun `expired running lease is reclaimed by the maintenance sweep`() = runBlocking {
        newScopedDatabase()
        val password = "correct horse battery staple"
        insertUser("u_del", "deljob-lease@example.test", password)
        assertNotNull(UserRepository().deleteAccount("u_del", password))

        var fakeNow = System.currentTimeMillis() + 1_000L
        transaction {
            AccountDeletionJobs.update({ AccountDeletionJobs.userId eq "u_del" }) {
                it[status] = AccountDeletionOrchestrator.STATUS_RUNNING
                it[updatedAt] = fakeNow - AccountDeletionOrchestrator.RUNNING_LEASE_MS - 1L
            }
        }
        val orchestrator = newOrchestrator(clock = { fakeNow })

        val processed = orchestrator.runDue()
        assertEquals(1, processed, "租约过期的 running 作业必须被维护循环重新认领")

        val row = transaction {
            AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.first()
        }
        assertEquals("done", row[AccountDeletionJobs.status])
    }
}
