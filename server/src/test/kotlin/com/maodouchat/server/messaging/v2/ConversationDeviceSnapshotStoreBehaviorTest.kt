package com.maodouchat.server.messaging.v2

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.ConversationVisibility
import com.maodouchat.server.repository.EncryptableDeviceDirectory
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.signal.libsignal.protocol.ecc.Curve

class ConversationDeviceSnapshotStoreBehaviorTest {

    private val databases = mutableListOf<Database>()

    @AfterEach
    fun tearDown() {
        databases.asReversed().forEach { db -> TransactionManager.closeAndUnregister(db) }
        databases.clear()
    }

    @Test
    fun `resolveAuthenticatedDevice returns confirmed device and fails closed`() = runBlocking {
        val db = connectDb("snapshot-auth-device")
        var directoryChecks = 0
        val spyDirectory = object : EncryptableDeviceDirectory {
            override suspend fun getConfirmedDeviceTargets(userIds: Collection<String>): Set<Pair<String, Int>> = emptySet()
            override fun getConfirmedDeviceTargetsInTx(userIds: Collection<String>): Set<Pair<String, Int>> = emptySet()
            override suspend fun getDeviceIds(userId: String, confirmedOnly: Boolean): List<Int> = emptyList()
            override suspend fun isDeviceConfirmed(userId: String, deviceId: Int): Boolean =
                isDeviceConfirmedInTx(userId, deviceId)
            override fun isDeviceConfirmedInTx(userId: String, deviceId: Int): Boolean {
                directoryChecks++
                return userId == "alice" && deviceId == 1
            }
        }
        val store = ConversationDeviceSnapshotStore(spyDirectory)
        assertNull(store.resolveAuthenticatedDevice("", "session-1"))
        assertNull(store.resolveAuthenticatedDevice("alice", " "))
        assertEquals(0, directoryChecks)

        transaction(db) {
            insertUser("alice")
            insertUser("bob")
            insertSession("sess-confirmed", "alice", 1)
            insertSession("sess-pending", "alice", 2)
            insertSession("sess-unbound", "alice", null)
            insertSession("sess-revoked", "alice", 1, revokedAt = 50L)
        }

        assertEquals(1, store.resolveAuthenticatedDevice("alice", "sess-confirmed"))
        assertNull(store.resolveAuthenticatedDevice("alice", "sess-pending"))
        assertNull(store.resolveAuthenticatedDevice("alice", "sess-unbound"))
        assertNull(store.resolveAuthenticatedDevice("alice", "sess-revoked"))
        assertNull(store.resolveAuthenticatedDevice("bob", "sess-confirmed"))
        assertNull(store.resolveAuthenticatedDevice("alice", "sess-missing"))
    }

    @Test
    fun `conversationSnapshot enforces missing participant and direct block guards`(): Unit = runBlocking {
        val db = connectDb("snapshot-guards")
        val store = ConversationDeviceSnapshotStore()
        transaction(db) {
            insertUser("alice")
            insertUser("bob")
            insertUser("carol")
            insertDeviceWithBundle("alice", 1)
            insertDeviceWithBundle("bob", 1)
            insertChat("direct-open", isGroup = false, memberRevision = 1L)
            insertParticipant("direct-open", "alice")
            insertParticipant("direct-open", "bob")
        }

        assertFailsWith<MessagingV2ConversationNotFoundException> {
            store.conversationSnapshot("missing-chat", "alice", 1)
        }
        assertFailsWith<MessagingV2NotParticipantException> {
            store.conversationSnapshot("direct-open", "carol", 1)
        }

        val openSnapshot = store.conversationSnapshot("direct-open", "alice", 1)
        assertEquals(listOf(ConversationDeviceTargetV2("bob", 1)), openSnapshot.targets)
        assertEquals(listOf("alice", "bob"), openSnapshot.deliverableParticipantUserIds)

        transaction(db) {
            BlockedUsers.insert {
                it[blockerId] = "bob"
                it[blockedId] = "alice"
            }
        }
        assertFailsWith<MessagingV2BlockedConversationException> {
            store.conversationSnapshot("direct-open", "alice", 1)
        }
    }

    @Test
    fun `group snapshot filters blocked peers before querying device directory`() = runBlocking {
        val db = connectDb("snapshot-group-filter")
        val requestedUserIds = mutableListOf<List<String>>()
        val spyDirectory = object : EncryptableDeviceDirectory {
            override suspend fun getConfirmedDeviceTargets(userIds: Collection<String>): Set<Pair<String, Int>> =
                getConfirmedDeviceTargetsInTx(userIds)
            override fun getConfirmedDeviceTargetsInTx(userIds: Collection<String>): Set<Pair<String, Int>> {
                requestedUserIds += userIds.toList()
                return setOf(
                    "alice" to 1,
                    "alice" to 2,
                    "bob" to 1,
                    "carol" to 1,
                    "dave" to 1,
                )
            }
            override suspend fun getDeviceIds(userId: String, confirmedOnly: Boolean): List<Int> = emptyList()
            override suspend fun isDeviceConfirmed(userId: String, deviceId: Int): Boolean = true
            override fun isDeviceConfirmedInTx(userId: String, deviceId: Int): Boolean = true
        }
        transaction(db) {
            listOf("alice", "bob", "carol", "dave").forEach(::insertUser)
            insertChat("group-filter", isGroup = true, memberRevision = 9L)
            listOf("dave", "bob", "alice", "carol").forEach { userId ->
                insertParticipant("group-filter", userId)
            }
            BlockedUsers.insert {
                it[blockerId] = "alice"
                it[blockedId] = "bob"
            }
            BlockedUsers.insert {
                it[blockerId] = "carol"
                it[blockedId] = "alice"
            }
        }

        val snapshot = ConversationDeviceSnapshotStore(spyDirectory)
            .conversationSnapshot("group-filter", "alice", 1)

        assertEquals(9L, snapshot.memberRevision)
        assertEquals(listOf("alice", "bob", "carol", "dave"), snapshot.participantUserIds)
        assertEquals(listOf("alice", "dave"), snapshot.deliverableParticipantUserIds)
        assertEquals(
            listOf(ConversationDeviceTargetV2("alice", 2), ConversationDeviceTargetV2("dave", 1)),
            snapshot.targets,
        )
        assertEquals(listOf(listOf("alice", "dave")), requestedUserIds)
    }

    @Test
    fun `blockedPeerIds matches ConversationVisibility semantics`() {
        val db = connectDb("snapshot-blocked-delegation")
        val store = ConversationDeviceSnapshotStore()
        transaction(db) {
            listOf("alice", "bob", "carol", "dave", "outsider").forEach(::insertUser)
            BlockedUsers.insert {
                it[blockerId] = "alice"
                it[blockedId] = "bob"
            }
            BlockedUsers.insert {
                it[blockerId] = "carol"
                it[blockedId] = "alice"
            }
            BlockedUsers.insert {
                it[blockerId] = "alice"
                it[blockedId] = "alice"
            }
            BlockedUsers.insert {
                it[blockerId] = "alice"
                it[blockedId] = "outsider"
            }
            val participants = listOf("alice", "bob", "bob", "carol", "dave", " ")
            val expected = ConversationVisibility.blockedPeerIdsInTx("alice", participants)
            assertEquals(setOf("bob", "carol"), expected)
            assertEquals(expected, store.blockedPeerIds("alice", participants))
            assertEquals(emptySet(), store.blockedPeerIds("alice", listOf("alice", " ")))
            assertEquals(emptySet(), store.blockedPeerIds("", participants))
        }
    }

    @Test
    fun `snapshot store follows newly connected database across serverTransaction calls`() = runBlocking {
        val store = ConversationDeviceSnapshotStore()
        val firstDb = connectDb("snapshot-db-first")
        transaction(firstDb) {
            insertUser("alice")
            insertDeviceWithBundle("alice", 1)
            insertSession("sess-switch", "alice", 1)
            insertChat("chat-switch", isGroup = true, memberRevision = 3L)
            insertParticipant("chat-switch", "alice")
        }
        assertEquals(1, store.resolveAuthenticatedDevice("alice", "sess-switch"))
        assertEquals(3L, store.conversationSnapshot("chat-switch", "alice", 1).memberRevision)

        val secondDb = connectDb("snapshot-db-second")
        transaction(secondDb) {
            insertUser("alice")
        }
        assertNull(store.resolveAuthenticatedDevice("alice", "sess-switch"))
        assertFailsWith<MessagingV2ConversationNotFoundException> {
            store.conversationSnapshot("chat-switch", "alice", 1)
        }

        transaction(secondDb) {
            insertDeviceWithBundle("alice", 2)
            insertSession("sess-switch", "alice", 2)
            insertChat("chat-switch", isGroup = true, memberRevision = 8L)
            insertParticipant("chat-switch", "alice")
        }
        assertEquals(2, store.resolveAuthenticatedDevice("alice", "sess-switch"))
        assertEquals(8L, store.conversationSnapshot("chat-switch", "alice", 2).memberRevision)
    }

    private fun connectDb(prefix: String): Database {
        val url = "jdbc:h2:mem:$prefix-${counter.incrementAndGet()}-${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val db = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        databases += db
        initDatabase()
        return db
    }

    private fun insertUser(id: String) {
        Users.insert {
            it[Users.id] = id
            it[Users.name] = id
            it[Users.email] = "$id@example.test"
            it[Users.passwordHash] = "x"
        }
    }

    private fun insertSession(sessionId: String, userId: String, deviceId: Int?, revokedAt: Long? = null) {
        AuthSessions.insert {
            it[AuthSessions.id] = sessionId
            it[AuthSessions.userId] = userId
            it[AuthSessions.signalDeviceId] = deviceId
            it[AuthSessions.revokedAt] = revokedAt
            it[AuthSessions.createdAt] = 10L
            it[AuthSessions.updatedAt] = 10L
        }
    }

    private fun insertChat(chatId: String, isGroup: Boolean, memberRevision: Long) {
        Chats.insert {
            it[Chats.id] = chatId
            it[Chats.isGroup] = isGroup
            it[Chats.chatType] = if (isGroup) "GROUP" else "DIRECT"
            it[Chats.memberRevision] = memberRevision
        }
    }

    private fun insertParticipant(chatId: String, userId: String) {
        ChatParticipants.insert {
            it[ChatParticipants.chatId] = chatId
            it[ChatParticipants.userId] = userId
            it[ChatParticipants.joinedAt] = 10L
        }
    }

    private fun insertDeviceWithBundle(userId: String, deviceId: Int) {
        SignalDevices.insert {
            it[SignalDevices.userId] = userId
            it[SignalDevices.deviceId] = deviceId
            it[SignalDevices.deviceName] = "$userId-$deviceId"
            it[SignalDevices.status] = "CONFIRMED"
            it[SignalDevices.confirmedAt] = 1L
            it[SignalDevices.confirmedByDeviceId] = 1
            it[SignalDevices.createdAt] = 1L
            it[SignalDevices.lastSeenAt] = 1L
        }
        val encoder = Base64.getEncoder()
        mapOf(
            "identity_key" to encoder.encodeToString(Curve.generateKeyPair().publicKey.serialize()),
            "registration_id" to (1000 + deviceId).toString(),
            "signed_pre_key" to encoder.encodeToString(Curve.generateKeyPair().publicKey.serialize()),
            "signed_pre_key_signature" to encoder.encodeToString(ByteArray(64)),
        ).forEach { (keyType, keyData) ->
            SignalKeys.insert {
                it[SignalKeys.id] = "$userId-$deviceId-$keyType-${UUID.randomUUID()}"
                it[SignalKeys.userId] = userId
                it[SignalKeys.deviceId] = deviceId
                it[SignalKeys.keyType] = keyType
                it[SignalKeys.keyData] = keyData
                it[SignalKeys.createdAt] = 1L
            }
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
