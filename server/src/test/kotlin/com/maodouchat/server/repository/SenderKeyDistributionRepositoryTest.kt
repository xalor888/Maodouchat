package com.maodouchat.server.repository

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v2 Sender Key coverage is derived from committed mailbox envelopes only. */
class SenderKeyDistributionRepositoryTest {

    private val databases = mutableListOf<Database>()
    private val counter = AtomicInteger()

    private fun setupDb(userIds: List<String> = listOf("u1", "u2")): Database {
        val dbUrl =
            "jdbc:h2:mem:skd-repo-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        val db = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        databases += db
        initDatabase()
        val now = System.currentTimeMillis()
        transaction(db) {
            userIds.forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
            Chats.insert {
                it[Chats.id] = "g1"
                it[Chats.isGroup] = true
                it[Chats.chatType] = "GROUP"
                it[Chats.groupName] = "skd"
                it[Chats.lastMessageType] = "TEXT"
                it[Chats.lastMessageTime] = now
            }
        }
        return db
    }

    @AfterEach
    fun tearDownDb() {
        databases.asReversed().forEach { db -> TransactionManager.closeAndUnregister(db) }
        databases.clear()
    }

    @Test
    fun `committed v2 sender key mailbox is authoritative coverage`() = runBlocking {
        val db = setupDb()
        val now = System.currentTimeMillis()
        transaction(db) {
            MessagingV2Messages.insert {
                it[MessagingV2Messages.id] = "sk_v2_1"
                it[MessagingV2Messages.conversationId] = "g1"
                it[MessagingV2Messages.senderUserId] = "u1"
                it[MessagingV2Messages.senderDeviceId] = 1
                it[MessagingV2Messages.kind] = "SENDER_KEY"
                it[MessagingV2Messages.recordClass] = "INTERNAL"
                it[MessagingV2Messages.groupRevision] = 11L
                it[MessagingV2Messages.clientTimestamp] = now
                it[MessagingV2Messages.serverTimestamp] = now
                it[MessagingV2Messages.requestDigest] = "digest-v2-sender-key"
            }
            listOf(1, 2).forEach { deviceId ->
                MessagingV2Envelopes.insert {
                    it[MessagingV2Envelopes.id] = "env-v2-$deviceId"
                    it[MessagingV2Envelopes.messageId] = "sk_v2_1"
                    it[MessagingV2Envelopes.recipientUserId] = "u2"
                    it[MessagingV2Envelopes.recipientDeviceId] = deviceId
                    it[MessagingV2Envelopes.ciphertextType] = "DIRECT"
                    it[MessagingV2Envelopes.ciphertext] = "ciphertext-$deviceId"
                    it[MessagingV2Envelopes.serverTimestamp] = now
                }
            }
        }

        val status = SenderKeyDistributionRepository().getStatus(
            chatId = "g1",
            senderId = "u1",
            epoch = 11L,
            expectedTargets = setOf("u2" to 1, "u2" to 2),
        )
        assertEquals(2, status.total)
        assertEquals(2, status.sent)
        assertEquals(0, status.pending)
        assertEquals(0, status.failed)
    }

    @Test
    fun `coverage unions all committed sender key envelopes for the epoch`() = runBlocking {
        val db = setupDb()
        val now = System.currentTimeMillis()
        transaction(db) {
            listOf(
                "sk_v2_epoch_1" to 1,
                "sk_v2_epoch_2" to 2,
            ).forEach { (messageId, deviceId) ->
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = messageId
                    it[MessagingV2Messages.conversationId] = "g1"
                    it[MessagingV2Messages.senderUserId] = "u1"
                    it[MessagingV2Messages.senderDeviceId] = 1
                    it[MessagingV2Messages.kind] = "SENDER_KEY"
                    it[MessagingV2Messages.recordClass] = "INTERNAL"
                    it[MessagingV2Messages.groupRevision] = 12L
                    it[MessagingV2Messages.clientTimestamp] = now
                    it[MessagingV2Messages.serverTimestamp] = now + deviceId
                    it[MessagingV2Messages.requestDigest] = "digest-$messageId"
                }
                MessagingV2Envelopes.insert {
                    it[MessagingV2Envelopes.id] = "env-$messageId"
                    it[MessagingV2Envelopes.messageId] = messageId
                    it[MessagingV2Envelopes.recipientUserId] = "u2"
                    it[MessagingV2Envelopes.recipientDeviceId] = deviceId
                    it[MessagingV2Envelopes.ciphertextType] = "DIRECT"
                    it[MessagingV2Envelopes.ciphertext] = "ciphertext-$deviceId"
                    it[MessagingV2Envelopes.serverTimestamp] = now
                }
            }
        }

        val status = SenderKeyDistributionRepository().getStatus(
            chatId = "g1",
            senderId = "u1",
            epoch = 12L,
            expectedTargets = setOf("u2" to 1, "u2" to 2),
        )

        assertEquals(2, status.sent)
        assertEquals(0, status.pending)
    }

    @Test
    fun `blockedPeerIds filters both directions and ignores blanks duplicates self and outsiders`() = runBlocking {
        val db = setupDb(listOf("u1", "u2", "u3", "u4", "u5"))
        transaction(db) {
            BlockedUsers.insert {
                it[blockerId] = "u1"
                it[blockedId] = "u2"
            }
            BlockedUsers.insert {
                it[blockerId] = "u3"
                it[blockedId] = "u1"
            }
            BlockedUsers.insert {
                it[blockerId] = "u1"
                it[blockedId] = "u1"
            }
            BlockedUsers.insert {
                it[blockerId] = "u1"
                it[blockedId] = "u5"
            }
        }

        val repository = SenderKeyDistributionRepository()
        assertEquals(
            setOf("u2", "u3"),
            repository.blockedPeerIds("u1", listOf("u1", "u2", "u2", "u3", "u4", " ")),
        )
        assertEquals(emptySet(), repository.blockedPeerIds("", listOf("u2")))
        assertEquals(emptySet(), repository.blockedPeerIds("u1", listOf("u1", " ")))
        assertEquals(emptySet(), repository.blockedPeerIds("u1", emptyList()))
    }

    @Test
    fun `getStatus returns empty status when no durable sender key exists`() = runBlocking {
        setupDb()
        val status = SenderKeyDistributionRepository().getStatus(
            chatId = "g1",
            senderId = "u1",
            expectedTargets = setOf("u2" to 1),
            senderDeviceId = 1,
        )
        assertEquals("g1", status.chatId)
        assertEquals(0L, status.epoch)
        assertEquals(0, status.total)
        assertEquals(0, status.sent)
        assertEquals(0, status.failed)
        assertEquals(0, status.pending)
        assertEquals(emptyList(), status.targets)
    }

    @Test
    fun `getStatus resolves latest durable epoch per sender device and sorts targets`() = runBlocking {
        val db = setupDb(listOf("u1", "u2", "u3"))
        val baseTime = 10_000L
        transaction(db) {
            insertSenderKeyEnvelope("sk_d1_e10", senderDeviceId = 1, epoch = 10L, serverTs = baseTime + 100L, recipientUserId = "u2", recipientDeviceId = 1)
            insertSenderKeyEnvelope("sk_d1_e12", senderDeviceId = 1, epoch = 12L, serverTs = baseTime + 200L, recipientUserId = "u3", recipientDeviceId = 1)
            insertSenderKeyEnvelope("sk_d2_e15", senderDeviceId = 2, epoch = 15L, serverTs = baseTime + 300L, recipientUserId = "u2", recipientDeviceId = 2)
        }

        val repository = SenderKeyDistributionRepository()
        val deviceOneStatus = repository.getStatus(
            chatId = "g1",
            senderId = "u1",
            expectedTargets = setOf("u3" to 1, "u2" to 2, "u2" to 1),
            senderDeviceId = 1,
        )
        assertEquals(12L, deviceOneStatus.epoch)
        assertEquals(3, deviceOneStatus.total)
        assertEquals(1, deviceOneStatus.sent)
        assertEquals(0, deviceOneStatus.failed)
        assertEquals(2, deviceOneStatus.pending)
        assertEquals(listOf("u2" to 1, "u2" to 2, "u3" to 1), deviceOneStatus.targets.map { it.userId to it.deviceId })
        assertEquals("PENDING", deviceOneStatus.targets[0].status)
        assertEquals("device_not_covered", deviceOneStatus.targets[0].error)
        assertEquals(0L, deviceOneStatus.targets[0].updatedAt)
        assertEquals("SENT", deviceOneStatus.targets[2].status)
        assertNull(deviceOneStatus.targets[2].error)
        assertTrue(deviceOneStatus.targets[2].updatedAt > 0L)

        val implicitTargetsStatus = repository.getStatus(
            chatId = "g1",
            senderId = "u1",
            epoch = 12L,
            senderDeviceId = 1,
        )
        assertEquals(1, implicitTargetsStatus.total)
        assertEquals(1, implicitTargetsStatus.sent)
        assertEquals("u3" to 1, implicitTargetsStatus.targets.single().let { it.userId to it.deviceId })

        val deviceTwoStatus = repository.getStatus(
            chatId = "g1",
            senderId = "u1",
            expectedTargets = setOf("u2" to 2),
            senderDeviceId = 2,
        )
        assertEquals(15L, deviceTwoStatus.epoch)
        assertEquals(1, deviceTwoStatus.sent)
        assertEquals(0, deviceTwoStatus.pending)
    }

    @Test
    fun `repository follows newly connected database across serverTransaction calls`() = runBlocking {
        val repository = SenderKeyDistributionRepository()
        val firstDb = setupDb()
        transaction(firstDb) {
            BlockedUsers.insert {
                it[blockerId] = "u1"
                it[blockedId] = "u2"
            }
            insertSenderKeyEnvelope("sk_first_db", senderDeviceId = 1, epoch = 21L, serverTs = 1_000L, recipientUserId = "u2", recipientDeviceId = 1)
        }
        assertEquals(setOf("u2"), repository.blockedPeerIds("u1", listOf("u1", "u2")))
        assertEquals(21L, repository.getStatus("g1", "u1", senderDeviceId = 1).epoch)

        val secondDb = setupDb()
        assertEquals(emptySet(), repository.blockedPeerIds("u1", listOf("u1", "u2")))
        assertEquals(0L, repository.getStatus("g1", "u1", senderDeviceId = 1).epoch)

        transaction(secondDb) {
            BlockedUsers.insert {
                it[blockerId] = "u2"
                it[blockedId] = "u1"
            }
            insertSenderKeyEnvelope("sk_second_db", senderDeviceId = 1, epoch = 30L, serverTs = 2_000L, recipientUserId = "u2", recipientDeviceId = 1)
        }
        assertEquals(setOf("u2"), repository.blockedPeerIds("u1", listOf("u1", "u2")))
        assertEquals(30L, repository.getStatus("g1", "u1", senderDeviceId = 1).epoch)
    }

    private fun insertSenderKeyEnvelope(
        messageId: String,
        senderDeviceId: Int,
        epoch: Long,
        serverTs: Long,
        recipientUserId: String,
        recipientDeviceId: Int,
    ) {
        MessagingV2Messages.insert {
            it[MessagingV2Messages.id] = messageId
            it[MessagingV2Messages.conversationId] = "g1"
            it[MessagingV2Messages.senderUserId] = "u1"
            it[MessagingV2Messages.senderDeviceId] = senderDeviceId
            it[MessagingV2Messages.kind] = "SENDER_KEY"
            it[MessagingV2Messages.recordClass] = "INTERNAL"
            it[MessagingV2Messages.groupRevision] = epoch
            it[MessagingV2Messages.clientTimestamp] = serverTs
            it[MessagingV2Messages.serverTimestamp] = serverTs
            it[MessagingV2Messages.requestDigest] = "digest-$messageId"
        }
        MessagingV2Envelopes.insert {
            it[MessagingV2Envelopes.id] = "env-$messageId"
            it[MessagingV2Envelopes.messageId] = messageId
            it[MessagingV2Envelopes.recipientUserId] = recipientUserId
            it[MessagingV2Envelopes.recipientDeviceId] = recipientDeviceId
            it[MessagingV2Envelopes.ciphertextType] = "DIRECT"
            it[MessagingV2Envelopes.ciphertext] = "ciphertext-$messageId"
            it[MessagingV2Envelopes.serverTimestamp] = serverTs
        }
    }
}
