package com.maodouchat.server.service

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.MessagingV2RecordClass
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.AttachmentMessageAlreadyUsedException
import com.maodouchat.server.repository.AttachmentNotAllowedException
import com.maodouchat.server.repository.AttachmentQuotaExceededException
import com.maodouchat.server.repository.AttachmentStatus
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.GroupMediaReferenceRepository
import com.maodouchat.server.repository.ROLE_ADMIN
import com.maodouchat.server.repository.ROLE_MEMBER
import com.maodouchat.server.repository.ROLE_OWNER
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class EncryptedAttachmentBehaviorTest {

    private var database: Database? = null
    private val repo = EncryptedAttachmentRepository()
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)

    @BeforeEach
    fun setUpDb() {
        val dbUrl =
            "jdbc:h2:mem:enc-attach-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `createUploadSession creates reuses unexpired match and replaces mismatched or expired pending rows`(): Unit = runBlocking {
        seedUser("u1")
        seedUser("u2")
        seedDirectChat("c1", "u1", "u2")
        val now = System.currentTimeMillis()
        val futureFirst = now + 60_000L
        val futureExtended = now + 120_000L

        val created = repo.createUploadSession(
            id = "att-1",
            chatId = "c1",
            uploaderId = "u1",
            pendingMessageId = "msg-1",
            sha256 = shaA,
            cipherSize = 100L,
            expiresAt = futureFirst,
            maxUserBytes = 500L,
        )
        assertFalse(created.reused)
        assertEquals(emptyList(), created.replacedIds)
        assertEquals(AttachmentStatus.UPLOADING.dbValue, created.record.status)
        assertEquals(0L, created.record.uploadedBytes)

        val reused = repo.createUploadSession(
            id = "att-unused",
            chatId = "c1",
            uploaderId = "u1",
            pendingMessageId = "msg-1",
            sha256 = shaA,
            cipherSize = 100L,
            expiresAt = futureExtended,
            maxUserBytes = 100L,
        )
        assertTrue(reused.reused)
        assertEquals("att-1", reused.record.id)
        assertEquals(futureExtended, reused.record.expiresAt)
        assertEquals(futureExtended, repo.get("att-1")?.expiresAt)

        val replaced = repo.createUploadSession(
            id = "att-2",
            chatId = "c1",
            uploaderId = "u1",
            pendingMessageId = "msg-1",
            sha256 = shaB,
            cipherSize = 120L,
            expiresAt = futureExtended,
            maxUserBytes = 120L,
        )
        assertFalse(replaced.reused)
        assertEquals(listOf("att-1"), replaced.replacedIds)
        assertNull(repo.get("att-1"))
        assertNotNull(repo.get("att-2"))

        seedAttachment(
            id = "att-expired",
            chatId = "c1",
            uploaderId = "u1",
            messageId = "msg-expired",
            sha256 = shaA,
            cipherSize = 100L,
            status = AttachmentStatus.UPLOADING.dbValue,
            createdAt = now - 20_000L,
            expiresAt = now - 1_000L,
        )
        val replacedExpired = repo.createUploadSession(
            id = "att-expired-new",
            chatId = "c1",
            uploaderId = "u1",
            pendingMessageId = "msg-expired",
            sha256 = shaA,
            cipherSize = 100L,
            expiresAt = futureExtended,
            maxUserBytes = 250L,
        )
        assertFalse(replacedExpired.reused)
        assertEquals(listOf("att-expired"), replacedExpired.replacedIds)
        assertNull(repo.get("att-expired"))
        assertNotNull(repo.get("att-expired-new"))
    }

    @Test
    fun `quota ignores expired rows credits replaceable rows and rejects overflow`(): Unit = runBlocking {
        seedUser("u1")
        seedUser("u2")
        seedDirectChat("c1", "u1", "u2")
        val now = System.currentTimeMillis()
        val future = now + 60_000L

        seedAttachment(
            id = "att-active",
            chatId = "c1",
            uploaderId = "u1",
            messageId = "msg-active",
            sha256 = shaA,
            cipherSize = 80L,
            status = AttachmentStatus.UPLOADING.dbValue,
            createdAt = now - 5_000L,
            expiresAt = future,
        )
        seedAttachment(
            id = "att-expired",
            chatId = "c1",
            uploaderId = "u1",
            messageId = "msg-old",
            sha256 = shaA,
            cipherSize = 500L,
            status = AttachmentStatus.UPLOADING.dbValue,
            createdAt = now - 10_000L,
            expiresAt = now - 1_000L,
        )
        seedAttachment(
            id = "att-never-expires",
            chatId = "c1",
            uploaderId = "u1",
            messageId = "msg-perm",
            sha256 = shaA,
            cipherSize = 20L,
            status = AttachmentStatus.COMMITTED.dbValue,
            createdAt = now - 9_000L,
            expiresAt = null,
        )

        assertTrue(repo.hasCapacityFor("u1", "c1", "msg-active", 80L, maxUserBytes = 100L))
        assertFalse(repo.hasCapacityFor("u1", "c1", "msg-new", 1L, maxUserBytes = 100L))
        assertTrue(repo.hasCapacityFor("u1", "c1", "msg-new", 50L, maxUserBytes = 150L))

        assertFailsWith<AttachmentQuotaExceededException> {
            repo.createUploadSession(
                id = "att-over",
                chatId = "c1",
                uploaderId = "u1",
                pendingMessageId = "msg-new",
                sha256 = shaB,
                cipherSize = 1L,
                expiresAt = future,
                maxUserBytes = 100L,
            )
        }
        assertFailsWith<AttachmentQuotaExceededException> {
            repo.createUploadSession(
                id = "att-reuse-over",
                chatId = "c1",
                uploaderId = "u1",
                pendingMessageId = "msg-active",
                sha256 = shaA,
                cipherSize = 80L,
                expiresAt = future,
                maxUserBytes = 90L,
            )
        }
        assertFailsWith<AttachmentQuotaExceededException> {
            repo.createReplacingPending(
                id = "att-replace-over",
                chatId = "c1",
                uploaderId = "u1",
                pendingMessageId = "msg-new",
                sha256 = shaB,
                cipherSize = 1L,
                expiresAt = future,
                maxUserBytes = 100L,
            )
        }
    }

    @Test
    fun `createReplacingPending writes uploaded row and enforces policy and message guards`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val future = now + 60_000L
        seedUser("owner")
        seedUser("admin")
        seedUser("member")
        seedUser("muted")
        seedUser("blocked")
        seedUser("deleted", deletedAt = now - 10L)
        seedUser("outsider")

        seedChat("direct", isGroup = false, chatType = ChatType.DIRECT)
        seedParticipant("direct", "owner", ROLE_MEMBER)
        seedParticipant("direct", "blocked", ROLE_MEMBER)
        transaction {
            BlockedUsers.insert {
                it[blockerId] = "blocked"
                it[blockedId] = "owner"
            }
        }

        seedChat("group", isGroup = true, chatType = ChatType.GROUP)
        seedParticipant("group", "owner", ROLE_OWNER)
        seedParticipant("group", "muted", ROLE_MEMBER, mutedUntil = now + 60_000L)
        seedParticipant("group", "member", ROLE_MEMBER)
        seedParticipant("group", "deleted", ROLE_MEMBER)

        seedChat("channel", isGroup = true, chatType = ChatType.CHANNEL)
        seedParticipant("channel", "owner", ROLE_OWNER)
        seedParticipant("channel", "admin", ROLE_ADMIN)
        seedParticipant("channel", "member", ROLE_MEMBER)

        val blockedError = assertFailsWith<AttachmentNotAllowedException> {
            repo.createUploadSession("att-blk", "direct", "owner", "m-blk", shaA, 50L, future, 500L)
        }
        assertEquals("blocked", blockedError.message)

        val outsiderError = assertFailsWith<AttachmentNotAllowedException> {
            repo.createReplacingPending("att-out", "group", "outsider", "m-out", shaA, 50L, future, 500L)
        }
        assertEquals("not_participant", outsiderError.message)

        val mutedError = assertFailsWith<AttachmentNotAllowedException> {
            repo.createUploadSession("att-mut", "group", "muted", "m-mut", shaA, 50L, future, 500L)
        }
        assertEquals("muted", mutedError.message)

        val channelError = assertFailsWith<AttachmentNotAllowedException> {
            repo.createReplacingPending("att-ch", "channel", "member", "m-ch", shaA, 50L, future, 500L)
        }
        assertEquals("channel_read_only", channelError.message)

        val adminChannelUpload = repo.createUploadSession(
            "att-ch-admin",
            "channel",
            "admin",
            "m-ch-admin",
            shaA,
            50L,
            future,
            500L,
        )
        assertEquals(AttachmentStatus.UPLOADING.dbValue, adminChannelUpload.record.status)

        val missingChatError = assertFailsWith<AttachmentNotAllowedException> {
            repo.createUploadSession("att-miss", "no-such-chat", "owner", "m-miss", shaA, 50L, future, 500L)
        }
        assertEquals("chat_not_found", missingChatError.message)

        assertFailsWith<AttachmentMessageAlreadyUsedException> {
            repo.createUploadSession("att-del", "group", "deleted", "m-del", shaA, 50L, future, 500L)
        }

        seedMessage("m-existing", "group", "owner", MessagingV2RecordClass.MESSAGE)
        assertFailsWith<AttachmentMessageAlreadyUsedException> {
            repo.createReplacingPending("att-ex", "group", "owner", "m-existing", shaA, 50L, future, 500L)
        }

        seedAttachment(
            id = "att-committed",
            chatId = "group",
            uploaderId = "owner",
            messageId = "m-committed",
            sha256 = shaA,
            cipherSize = 40L,
            status = AttachmentStatus.COMMITTED.dbValue,
            createdAt = now - 5_000L,
            expiresAt = future,
        )
        assertFailsWith<AttachmentMessageAlreadyUsedException> {
            repo.createReplacingPending("att-com-new", "group", "owner", "m-committed", shaB, 40L, future, 500L)
        }

        val initial = repo.createUploadSession("att-init", "group", "member", "m-ok", shaA, 60L, future, 500L)
        assertEquals(AttachmentStatus.UPLOADING.dbValue, initial.record.status)
        val replacedIds = repo.createReplacingPending("att-final", "group", "member", "m-ok", shaB, 70L, future, 500L)
        assertEquals(listOf("att-init"), replacedIds)
        val saved = repo.get("att-final")
        assertNotNull(saved)
        assertEquals(AttachmentStatus.UPLOADED.dbValue, saved.status)
        assertEquals(70L, saved.uploadedBytes)
        assertEquals(70L, saved.cipherSize)
    }

    @Test
    fun `progress updates are monotonic markUploaded is idempotent and removeUncommitted protects committed rows`(): Unit = runBlocking {
        seedUser("u1")
        seedUser("u2")
        seedDirectChat("c1", "u1", "u2")
        val future = System.currentTimeMillis() + 60_000L

        repo.createUploadSession("att-prog", "c1", "u1", "msg-prog", shaA, 200L, future, 1_000L)

        assertFalse(repo.updateUploadProgress("missing", "u1", 10L))
        assertFalse(repo.updateUploadProgress("att-prog", "u2", 10L))
        assertTrue(repo.updateUploadProgress("att-prog", "u1", 120L))
        assertEquals(120L, repo.get("att-prog")?.uploadedBytes)
        assertTrue(repo.updateUploadProgress("att-prog", "u1", 80L))
        assertEquals(120L, repo.get("att-prog")?.uploadedBytes)
        assertFalse(repo.updateUploadProgress("att-prog", "u1", 201L))
        assertEquals(120L, repo.get("att-prog")?.uploadedBytes)

        assertFalse(repo.markUploaded("missing", "u1"))
        assertFalse(repo.markUploaded("att-prog", "u2"))
        assertTrue(repo.markUploaded("att-prog", "u1"))
        val uploaded = repo.get("att-prog")
        assertNotNull(uploaded)
        assertEquals(AttachmentStatus.UPLOADED.dbValue, uploaded.status)
        assertEquals(200L, uploaded.uploadedBytes)
        assertTrue(repo.markUploaded("att-prog", "u1"))
        assertTrue(repo.updateUploadProgress("att-prog", "u1", 50L))

        assertFalse(repo.removeUncommitted("att-prog", "u2"))
        assertTrue(repo.removeUncommitted("att-prog", "u1"))
        assertNull(repo.get("att-prog"))

        seedAttachment(
            id = "att-committed",
            chatId = "c1",
            uploaderId = "u1",
            messageId = "msg-c",
            sha256 = shaA,
            cipherSize = 50L,
            status = AttachmentStatus.COMMITTED.dbValue,
            createdAt = 100L,
            expiresAt = future,
        )
        assertFalse(repo.removeUncommitted("att-committed", "u1"))
        assertNotNull(repo.get("att-committed"))
        assertTrue(repo.markUploaded("att-committed", "u1"))
    }

    @Test
    fun `commit service verifies live message binding exposes allIds and deletes by expiry message or uploader`(): Unit = runBlocking {
        seedUser("u1")
        seedUser("u2")
        seedDirectChat("c1", "u1", "u2")
        seedDirectChat("c2", "u1", "u2")
        seedMessage("msg-live", "c1", "u1", MessagingV2RecordClass.MESSAGE)
        seedMessage("msg-event", "c1", "u1", MessagingV2RecordClass.EVENT)

        seedAttachment("att-live", "c1", "u1", "msg-live", shaA, 10L, AttachmentStatus.COMMITTED.dbValue, 10L, 1_000L)
        seedAttachment("att-event", "c1", "u1", "msg-event", shaA, 10L, AttachmentStatus.COMMITTED.dbValue, 20L, 1_000L)
        seedAttachment("att-wrong-sender", "c1", "u2", "msg-live", shaA, 10L, AttachmentStatus.COMMITTED.dbValue, 30L, 1_000L)
        seedAttachment("att-wrong-chat", "c2", "u1", "msg-live", shaA, 10L, AttachmentStatus.COMMITTED.dbValue, 40L, 1_000L)
        seedAttachment("att-null-msg", "c1", "u1", null, shaA, 10L, AttachmentStatus.COMMITTED.dbValue, 50L, 1_000L)
        seedAttachment("att-uploaded", "c1", "u1", "msg-live", shaA, 10L, AttachmentStatus.UPLOADED.dbValue, 60L, 500L)
        seedAttachment("att-exp-1", "c1", "u1", "msg-e1", shaA, 10L, AttachmentStatus.UPLOADING.dbValue, 5L, 500L)
        seedAttachment("att-exp-2", "c1", "u2", "msg-e2", shaA, 10L, AttachmentStatus.STAGED.dbValue, 15L, 1_000L)
        seedAttachment("att-future", "c1", "u2", "msg-f", shaA, 10L, AttachmentStatus.UPLOADING.dbValue, 70L, 2_000L)
        seedAttachment("att-no-exp", "c1", "u2", "msg-n", shaA, 10L, AttachmentStatus.UPLOADING.dbValue, 80L, null)

        assertTrue(repo.isBoundToLiveMessage("att-live"))
        assertFalse(repo.isBoundToLiveMessage("att-event"))
        assertFalse(repo.isBoundToLiveMessage("att-wrong-sender"))
        assertFalse(repo.isBoundToLiveMessage("att-wrong-chat"))
        assertFalse(repo.isBoundToLiveMessage("att-null-msg"))
        assertFalse(repo.isBoundToLiveMessage("att-uploaded"))
        assertFalse(repo.isBoundToLiveMessage("missing"))

        val mediaRef = MediaReferenceService(repo, GroupMediaReferenceRepository())
        assertEquals(repo.allIds(), mediaRef.allReferencedAttachmentIds())

        val expiredDeleted = repo.deleteExpired(now = 1_000L)
        assertEquals(listOf("att-exp-1", "att-exp-2", "att-uploaded"), expiredDeleted)
        assertNotNull(repo.get("att-live"))
        assertNotNull(repo.get("att-future"))
        assertNotNull(repo.get("att-no-exp"))

        val messageDeleted = repo.deleteForMessage("msg-live")
        assertEquals(setOf("att-live", "att-wrong-sender", "att-wrong-chat"), messageDeleted.toSet())
        assertNull(repo.get("att-live"))

        val uploaderDeleted = repo.deleteForUploader("u1")
        assertEquals(setOf("att-event", "att-null-msg"), uploaderDeleted.toSet())
        assertEquals(setOf("att-future", "att-no-exp"), repo.allIds())
    }

    private fun seedUser(id: String, deletedAt: Long? = null) {
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = "user-$id"
                it[Users.email] = "$id@example.com"
                it[Users.passwordHash] = "x"
                it[Users.deletedAt] = deletedAt
            }
        }
    }

    private fun seedChat(id: String, isGroup: Boolean, chatType: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = id
                it[Chats.isGroup] = isGroup
                it[Chats.chatType] = chatType
                it[Chats.groupName] = if (isGroup) "group-$id" else null
            }
        }
    }

    private fun seedDirectChat(id: String, firstUserId: String, secondUserId: String) {
        seedChat(id, isGroup = false, chatType = ChatType.DIRECT)
        seedParticipant(id, firstUserId, ROLE_MEMBER)
        seedParticipant(id, secondUserId, ROLE_MEMBER)
    }

    private fun seedParticipant(chatId: String, userId: String, role: String, mutedUntil: Long = 0L) {
        transaction {
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = userId
                it[ChatParticipants.role] = role
                it[ChatParticipants.mutedUntil] = mutedUntil
                it[ChatParticipants.joinedAt] = 1L
            }
        }
    }

    private fun seedMessage(id: String, chatId: String, senderId: String, recordClass: String) {
        transaction {
            MessagingV2Messages.insert {
                it[MessagingV2Messages.id] = id
                it[MessagingV2Messages.conversationId] = chatId
                it[MessagingV2Messages.senderUserId] = senderId
                it[MessagingV2Messages.senderDeviceId] = 1
                it[MessagingV2Messages.kind] = "TEXT"
                it[MessagingV2Messages.recordClass] = recordClass
                it[MessagingV2Messages.clientTimestamp] = 1L
                it[MessagingV2Messages.serverTimestamp] = 1L
                it[MessagingV2Messages.requestDigest] = id.padEnd(64, 'd').take(64)
            }
        }
    }

    private fun seedAttachment(
        id: String,
        chatId: String,
        uploaderId: String,
        messageId: String?,
        sha256: String,
        cipherSize: Long,
        status: String,
        createdAt: Long,
        expiresAt: Long?,
    ) {
        transaction {
            EncryptedAttachments.insert {
                it[EncryptedAttachments.id] = id
                it[EncryptedAttachments.chatId] = chatId
                it[EncryptedAttachments.uploaderId] = uploaderId
                it[EncryptedAttachments.messageId] = messageId
                it[EncryptedAttachments.cipherSha256] = sha256
                it[EncryptedAttachments.cipherSize] = cipherSize
                it[EncryptedAttachments.uploadedBytes] = if (status == AttachmentStatus.UPLOADING.dbValue) 0L else cipherSize
                it[EncryptedAttachments.status] = status
                it[EncryptedAttachments.createdAt] = createdAt
                it[EncryptedAttachments.expiresAt] = expiresAt
            }
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
