package com.maodouchat.server.service

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.AccountDeletionJobs
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.GroupMediaReferenceRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.adminDeactivateAccount
import com.maodouchat.server.repository.deleteAccount
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountDeletionBehaviorTest {

    private var database: Database? = null
    private val password = "correct horse battery staple"
    private val dbCounter = AtomicInteger()

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:account-del-r14-${kotlin.random.Random.nextInt(1_000_000)}-${dbCounter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { db -> TransactionManager.closeAndUnregister(db) }
        database = null
    }

    private fun insertUser(id: String, email: String = "$id@test.local") {
        val hash = BCrypt.withDefaults().hashToString(4, password.toCharArray())
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = email
                it[passwordHash] = hash
                it[status] = "在线"
            }
        }
    }

    private fun seedGroup(
        chatId: String,
        groupAvatar: String?,
        vararg members: Pair<String, String>,
        isGroup: Boolean = true,
    ) {
        val now = System.currentTimeMillis()
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = isGroup
                it[chatType] = if (isGroup) "GROUP" else "DIRECT"
                it[groupName] = if (isGroup) "Group $chatId" else null
                it[Chats.groupAvatar] = groupAvatar
            }
            members.forEach { (userId, role) ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = userId
                    it[ChatParticipants.role] = role
                    it[joinedAt] = now
                }
            }
        }
    }

    private fun newOrchestrator(
        clock: () -> Long,
        disconnectSessions: suspend (String, String) -> Unit = { _, _ -> },
        broadcastGroupRevision: suspend (String, String, List<String>) -> Unit = { _, _, _ -> },
        backoffMs: (Int) -> Long = { 1_000L },
    ): AccountDeletionOrchestrator = AccountDeletionOrchestrator(
        sessionService = SessionService(),
        encryptedAttachmentRepo = EncryptedAttachmentRepository(),
        postRepo = PostRepository(),
        groupMediaReferenceRepo = GroupMediaReferenceRepository(),
        disconnectSessions = disconnectSessions,
        broadcastGroupRevision = broadcastGroupRevision,
        clock = clock,
        backoffMs = backoffMs,
    )

    @Test
    fun `deleteAccount rejects wrong password and adminDeactivateAccount writes audit and job atomically`() = runBlocking {
        setupDb()
        insertUser("u_del")
        insertUser("u_admin")
        val repo = UserRepository()

        assertNull(repo.deleteAccount("u_del", "wrong password"))
        transaction {
            assertEquals(0L, AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.count())
            assertNull(Users.selectAll().where { Users.id eq "u_del" }.first()[Users.deletedAt])
        }

        val deactivated = assertNotNull(repo.adminDeactivateAccount("u_del", "u_admin"))
        assertNull(repo.adminDeactivateAccount("u_del", "u_admin"))
        transaction {
            val job = AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.single()
            assertEquals(AccountDeletionOrchestrator.STATUS_PENDING, job[AccountDeletionJobs.status])
            assertEquals(0, job[AccountDeletionJobs.attempts])
            assertEquals(deactivated.deletedAt, job[AccountDeletionJobs.deletedAt])

            val audit = ModerationAuditLog.selectAll().where { ModerationAuditLog.userId eq "u_del" }.single()
            assertEquals("ADMIN_ACCOUNT_DEACTIVATED", audit[ModerationAuditLog.action])
            assertEquals("u_admin", audit[ModerationAuditLog.actorId])
        }
    }

    @Test
    fun `orchestrator handles missing job, step failure retry, early reject, and done idempotency`() = runBlocking {
        setupDb()
        insertUser("u_del")
        insertUser("u_other")
        seedGroup("g_shared", groupAvatar = null, "u_del" to "OWNER", "u_other" to "MEMBER")
        assertNotNull(UserRepository().deleteAccount("u_del", password))

        var fakeNow = System.currentTimeMillis() + 5_000L
        var failDisconnect = true
        val broadcasts = mutableListOf<Triple<String, String, List<String>>>()
        val orchestrator = newOrchestrator(
            clock = { fakeNow },
            disconnectSessions = { _, _ -> if (failDisconnect) throw IllegalStateException("ws down") },
            broadcastGroupRevision = { actorId, chatId, recipients ->
                broadcasts += Triple(actorId, chatId, recipients)
            },
        )

        assertEquals(AccountDeletionCleanupNotFound, orchestrator.run("u_missing"))

        val retry = assertIs<AccountDeletionCleanupRetryScheduled>(orchestrator.run("u_del"))
        assertEquals(1, retry.attempts)
        assertTrue(retry.error.contains("disconnectSessions"))
        assertEquals(fakeNow + 1_000L, retry.nextAttemptAt)
        assertEquals(listOf(Triple("u_del", "g_shared", listOf("u_other"))), broadcasts)

        assertEquals(AccountDeletionCleanupAlreadyRunning, orchestrator.run("u_del"))

        failDisconnect = false
        fakeNow += 2_000L
        assertEquals(AccountDeletionCleanupCompleted, orchestrator.run("u_del"))
        assertEquals(AccountDeletionCleanupAlreadyDone, orchestrator.run("u_del"))
        transaction {
            val job = AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_del" }.single()
            assertEquals(AccountDeletionOrchestrator.STATUS_DONE, job[AccountDeletionJobs.status])
            assertNull(job[AccountDeletionJobs.lastError])
        }
    }

    @Test
    fun `orchestrator releases running claim back to pending on coroutine cancellation`() = runBlocking {
        setupDb()
        insertUser("u_cancel")
        assertNotNull(UserRepository().deleteAccount("u_cancel", password))

        val enteredDisconnect = CompletableDeferred<Unit>()
        val fakeNow = System.currentTimeMillis() + 5_000L
        val orchestrator = newOrchestrator(
            clock = { fakeNow },
            disconnectSessions = { _, _ ->
                enteredDisconnect.complete(Unit)
                awaitCancellation()
            },
        )

        val runner = launch { orchestrator.run("u_cancel") }
        enteredDisconnect.await()
        runner.cancel()
        runner.join()

        transaction {
            val job = AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_cancel" }.single()
            assertEquals(AccountDeletionOrchestrator.STATUS_PENDING, job[AccountDeletionJobs.status])
            assertEquals(0, job[AccountDeletionJobs.attempts])
        }
    }

    @Test
    fun `orchestrator schedules retry on corrupt payload and reclaims expired leases in runDue`() = runBlocking {
        setupDb()
        insertUser("u_corrupt")
        insertUser("u_lease")
        insertUser("u_due")
        val repo = UserRepository()
        assertNotNull(repo.deleteAccount("u_corrupt", password))
        assertNotNull(repo.deleteAccount("u_lease", password))
        assertNotNull(repo.deleteAccount("u_due", password))

        val fakeNow = System.currentTimeMillis() + 10_000L
        transaction {
            AccountDeletionJobs.update({ AccountDeletionJobs.userId eq "u_corrupt" }) {
                it[payload] = "{invalid-json"
                it[nextAttemptAt] = fakeNow - 500L
            }
            AccountDeletionJobs.update({ AccountDeletionJobs.userId eq "u_lease" }) {
                it[status] = AccountDeletionOrchestrator.STATUS_RUNNING
                it[updatedAt] = fakeNow - AccountDeletionOrchestrator.RUNNING_LEASE_MS - 1L
                it[nextAttemptAt] = fakeNow - 2_000L
            }
            AccountDeletionJobs.update({ AccountDeletionJobs.userId eq "u_due" }) {
                it[nextAttemptAt] = fakeNow - 1_000L
            }
        }

        val orchestrator = newOrchestrator(clock = { fakeNow })
        val corruptOutcome = assertIs<AccountDeletionCleanupRetryScheduled>(orchestrator.run("u_corrupt"))
        assertTrue(corruptOutcome.error.startsWith("payload:"))

        val claimedOne = orchestrator.runDue(limit = 1)
        assertEquals(1, claimedOne)
        transaction {
            assertEquals(
                AccountDeletionOrchestrator.STATUS_DONE,
                AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_lease" }.single()[AccountDeletionJobs.status],
            )
            assertEquals(
                AccountDeletionOrchestrator.STATUS_PENDING,
                AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_due" }.single()[AccountDeletionJobs.status],
            )
        }

        val claimedNext = orchestrator.runDue(limit = 5)
        assertEquals(1, claimedNext)
        transaction {
            assertEquals(
                AccountDeletionOrchestrator.STATUS_DONE,
                AccountDeletionJobs.selectAll().where { AccountDeletionJobs.userId eq "u_due" }.single()[AccountDeletionJobs.status],
            )
        }
    }

    @Test
    fun `group media reference repository and facade query distinct group avatar references`() = runBlocking {
        setupDb()
        insertUser("u_a")
        insertUser("u_b")
        val sharedUrl = "http://localhost/api/chats/g1/avatar/file/group_g1_aaaaaaaa.jpg"
        val otherUrl = "http://localhost/api/chats/g3/avatar/file/group_g3_bbbbbbbb.jpg"
        val directUrl = "http://localhost/api/chats/d1/avatar/file/group_d1_cccccccc.jpg"
        seedGroup("g1", groupAvatar = sharedUrl, "u_a" to "OWNER")
        seedGroup("g2", groupAvatar = sharedUrl, "u_a" to "MEMBER")
        seedGroup("g3", groupAvatar = otherUrl, "u_b" to "OWNER")
        seedGroup("d1", groupAvatar = directUrl, "u_a" to "MEMBER", "u_b" to "MEMBER", isGroup = false)

        val mediaRepo = GroupMediaReferenceRepository()
        val mediaService = MediaReferenceService(EncryptedAttachmentRepository(), mediaRepo)

        assertEquals(listOf(sharedUrl), mediaRepo.avatarUrlsForParticipant("u_a"))
        assertTrue(mediaRepo.isAvatarUrlReferenced(sharedUrl))
        assertFalse(mediaRepo.isAvatarUrlReferenced("http://localhost/api/chats/gx/avatar/file/group_gx_dddddddd.jpg"))
        assertEquals(
            setOf("group_g1_aaaaaaaa.jpg", "group_g3_bbbbbbbb.jpg", "group_d1_cccccccc.jpg"),
            mediaRepo.allReferencedAvatarFilenames(),
        )
        assertEquals(
            mediaRepo.allReferencedAvatarFilenames(),
            mediaService.allReferencedGroupAvatarFilenames(),
        )
    }
}
