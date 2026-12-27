package com.maodouchat.server.repository

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.DeviceEventSequences
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.RefreshTokens
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.messaging.v2.ConversationDeviceSnapshotStore
import com.maodouchat.server.messaging.v2.DeviceTarget
import com.maodouchat.server.service.IdentitySecurityEventPolicy
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.signal.libsignal.protocol.ecc.Curve
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceRegistryBehaviorTest {

    private val databases = mutableListOf<Database>()

    @AfterEach
    fun tearDown() {
        databases.asReversed().forEach { db -> TransactionManager.closeAndUnregister(db) }
        databases.clear()
    }

    @Test
    fun `directory queries, metadata filtering, and rename guards preserve semantics`() = runBlocking {
        val db = connectDb("device-behavior-queries")
        seedUser(db, USER_ID)
        val registry = DeviceRegistry()
        val primaryIdentity = newPublicKey()
        val secondaryIdentity = newPublicKey()
        val orphanIdentity = newPublicKey()

        registry.touchDevice(USER_ID, 1, "  Primary Phone  ")
        registry.touchDevice(USER_ID, 2, "   ")
        insertFullBundle(db, USER_ID, 1, primaryIdentity)
        insertIdentityKey(db, USER_ID, 2, secondaryIdentity)
        insertFullBundle(db, USER_ID, 3, orphanIdentity)

        assertEquals(emptySet(), registry.getConfirmedDeviceTargets(listOf("", "  ")))
        assertEquals(setOf(USER_ID to 1), registry.getConfirmedDeviceTargets(listOf(USER_ID, USER_ID, " ")))
        assertEquals(listOf(1), registry.getDeviceIds(USER_ID, confirmedOnly = true))
        assertEquals(listOf(1, 2, 3), registry.getDeviceIds(USER_ID, confirmedOnly = false))

        val confirmedOnly = registry.getDeviceInfos(USER_ID, currentDeviceId = 1, includePending = false)
        assertEquals(1, confirmedOnly.size)
        assertEquals("Primary Phone", confirmedOnly.single().deviceName)
        assertTrue(confirmedOnly.single().isCurrent)
        assertEquals(primaryIdentity, confirmedOnly.single().identityKey)

        val includingPending = registry.getDeviceInfos(USER_ID, currentDeviceId = 2, includePending = true)
        assertEquals(listOf(1, 2), includingPending.map { info -> info.deviceId })
        assertEquals("我的设备", includingPending.last().deviceName)
        assertTrue(includingPending.last().isCurrent)
        assertFalse(includingPending.first().isCurrent)

        assertFalse(registry.updateDeviceName(USER_ID, 1, "   "))
        assertFalse(registry.updateDeviceName(USER_ID, 9, "Ghost"))
        assertTrue(registry.updateDeviceName(USER_ID, 1, "  ${"x".repeat(60)}  "))
        assertEquals("x".repeat(50), registry.getDeviceInfos(USER_ID).single().deviceName)

        val snapshotTargets = transaction(db) {
            ConversationDeviceSnapshotStore(registry)
                .confirmedEncryptableDeviceTargets(listOf(USER_ID))
        }
        assertEquals(setOf(DeviceTarget(USER_ID, 1)), snapshotTargets.toSet())

        val confirmedInTx = transaction(db) {
            registry.isDeviceConfirmedInTx(USER_ID, 1) to registry.isDeviceConfirmedInTx(USER_ID, 2)
        }
        assertEquals(true to false, confirmedInTx)
    }

    @Test
    fun `auth session binding queries fail closed for revoked, pending, and unbound sessions`() = runBlocking {
        val db = connectDb("device-behavior-sessions")
        seedUser(db, USER_ID)
        seedUser(db, OTHER_USER_ID)
        val registry = DeviceRegistry()
        registry.touchDevice(USER_ID, 1)
        registry.touchDevice(USER_ID, 2)

        val confirmedSession = insertSession(db, USER_ID, 1)
        val pendingSession = insertSession(db, USER_ID, 2)
        val unboundSession = insertSession(db, USER_ID, null)
        val revokedSession = insertSession(db, USER_ID, 1, revokedAt = 100L)
        val outOfRangeSession = insertSession(db, USER_ID, 300)

        assertTrue(registry.isAuthSessionBoundToDevice(USER_ID, confirmedSession, 1))
        assertFalse(registry.isAuthSessionBoundToDevice(OTHER_USER_ID, confirmedSession, 1))
        assertFalse(registry.isAuthSessionBoundToDevice(USER_ID, revokedSession, 1))
        assertFalse(registry.isAuthSessionBoundToDevice(USER_ID, confirmedSession, 0))
        assertFalse(registry.isAuthSessionBoundToDevice("", confirmedSession, 1))

        assertEquals(1, registry.getConfirmedDeviceForAuthSession(USER_ID, confirmedSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(USER_ID, pendingSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(USER_ID, unboundSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(USER_ID, revokedSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(USER_ID, outOfRangeSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(OTHER_USER_ID, confirmedSession))
        assertNull(registry.getConfirmedDeviceForAuthSession(USER_ID, ""))

        assertEquals(1, registry.getDeviceIdForAuthSession(confirmedSession))
        assertEquals(2, registry.getDeviceIdForAuthSession(pendingSession))
        assertNull(registry.getDeviceIdForAuthSession(unboundSession))
        assertNull(registry.getDeviceIdForAuthSession("missing-session"))
    }

    @Test
    fun `delete device atomically revokes session, refresh, push token, and retired envelopes`() = runBlocking {
        val db = connectDb("device-behavior-delete")
        seedUser(db, USER_ID)
        val registry = DeviceRegistry()
        registry.touchDevice(USER_ID, 1)
        registry.touchDevice(USER_ID, 2)
        insertIdentityKey(db, USER_ID, 1, newPublicKey())
        insertIdentityKey(db, USER_ID, 2, newPublicKey())

        val sessionTwo = insertSession(db, USER_ID, 2)
        val chatId = insertChat(db, "chat-delete")
        val messageId = insertMessage(db, chatId, "msg-delete")
        insertEnvelope(db, "env-1", messageId, USER_ID, 1)
        insertEnvelope(db, "env-2", messageId, USER_ID, 2)
        transaction(db) {
            RefreshTokens.insert {
                it[tokenHash] = "rt-hash-2"
                it[userId] = USER_ID
                it[sessionId] = sessionTwo
                it[createdAt] = 10L
                it[expiresAt] = 999_999L
            }
            PushTokens.insert {
                it[userId] = USER_ID
                it[deviceId] = "push-2"
                it[authSessionId] = sessionTwo
                it[token] = "token-push-2"
            }
        }

        val outcome = registry.deleteDeviceAndRevokeSessionsGuarded(USER_ID, 2)
        assertEquals(DeleteDeviceResult.DELETED, outcome.result)
        assertEquals(setOf(sessionTwo), outcome.revokedSessionIds)
        assertEquals(DeleteDeviceResult.NOT_FOUND, registry.deleteDeviceGuarded("missing-user", 1))

        transaction(db) {
            val revokedAt = AuthSessions.selectAll()
                .where { AuthSessions.id eq sessionTwo }
                .single()[AuthSessions.revokedAt]
            assertNotNull(revokedAt)

            val refreshRevokedAt = RefreshTokens.selectAll()
                .where { RefreshTokens.tokenHash eq "rt-hash-2" }
                .single()[RefreshTokens.revokedAt]
            assertNotNull(refreshRevokedAt)

            assertEquals(0L, PushTokens.selectAll().where { PushTokens.authSessionId eq sessionTwo }.count())
            assertEquals(0L, SignalDevices.selectAll().where { (SignalDevices.userId eq USER_ID) and (SignalDevices.deviceId eq 2) }.count())
            assertEquals(0L, SignalKeys.selectAll().where { (SignalKeys.userId eq USER_ID) and (SignalKeys.deviceId eq 2) }.count())
            val remainingEnvelopes = MessagingV2Envelopes.selectAll()
                .where { MessagingV2Envelopes.recipientUserId eq USER_ID }
                .map { row -> row[MessagingV2Envelopes.recipientDeviceId] }
            assertEquals(listOf(1), remainingEnvelopes)
        }
    }

    @Test
    fun `reset clears envelopes, event sequences, push tokens, and records security event`() = runBlocking {
        val db = connectDb("device-behavior-reset")
        seedUser(db, USER_ID)
        val registry = DeviceRegistry()
        registry.touchDevice(USER_ID, 1)
        insertIdentityKey(db, USER_ID, 1, newPublicKey())
        val boundSession = insertSession(db, USER_ID, 1)
        val chatId = insertChat(db, "chat-reset")
        val messageId = insertMessage(db, chatId, "msg-reset")
        insertEnvelope(db, "env-reset", messageId, USER_ID, 1)
        transaction(db) {
            PushTokens.insert {
                it[userId] = USER_ID
                it[deviceId] = "push-reset"
                it[authSessionId] = boundSession
                it[token] = "token-reset"
            }
            DeviceEventSequences.insert {
                it[userId] = USER_ID
                it[deviceId] = 1
                it[eventType] = "WS_SYNC"
                it[lastAppliedSeq] = 7L
                it[lastEventAt] = 50L
            }
        }

        assertNull(registry.resetDeviceIdentity("missing-user"))
        val outcome = registry.resetDeviceIdentity(USER_ID)
        assertNotNull(outcome)
        assertEquals(listOf(1), outcome.clearedDeviceIds)
        assertEquals(setOf(boundSession), outcome.detachedSessionIds)

        transaction(db) {
            assertEquals(0L, PushTokens.selectAll().where { PushTokens.userId eq USER_ID }.count())
            assertEquals(0L, MessagingV2Envelopes.selectAll().where { MessagingV2Envelopes.recipientUserId eq USER_ID }.count())
            assertEquals(0L, DeviceEventSequences.selectAll().where { DeviceEventSequences.userId eq USER_ID }.count())
            val auditActions = ModerationAuditLog.selectAll()
                .where { ModerationAuditLog.userId eq USER_ID }
                .map { row -> row[ModerationAuditLog.action] }
            assertEquals(listOf(IdentitySecurityEventPolicy.ACTION_IDENTITY_RESET), auditActions)
        }
    }

    @Test
    fun `device registry follows newly connected database across serverTransaction calls`() = runBlocking {
        val firstDb = connectDb("device-db-first")
        seedUser(firstDb, USER_ID)
        val registry = DeviceRegistry()
        registry.touchDevice(USER_ID, 1, "First Db Device")
        assertTrue(registry.isDeviceConfirmed(USER_ID, 1))

        val secondDb = connectDb("device-db-second")
        seedUser(secondDb, USER_ID)
        assertFalse(registry.isDeviceConfirmed(USER_ID, 1))

        registry.touchDevice(USER_ID, 2, "Second Db Device")
        assertTrue(registry.isDeviceConfirmed(USER_ID, 2))
        val secondDbDevices: List<Int> = transaction(secondDb) {
            SignalDevices.selectAll()
                .where { SignalDevices.userId eq USER_ID }
                .map { row -> row[SignalDevices.deviceId] }
        }
        assertEquals(listOf(2), secondDbDevices)
    }

    private fun connectDb(prefix: String): Database {
        val url = "jdbc:h2:mem:$prefix-${counter.incrementAndGet()}-${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        val db = Database.connect(url, driver = "org.h2.Driver", user = "sa", password = "")
        databases += db
        initDatabase()
        return db
    }

    private fun seedUser(db: Database, id: String) {
        transaction(db) {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = id
                it[Users.email] = "$id@example.test"
                it[Users.passwordHash] = PASSWORD_HASH
            }
        }
    }

    private fun insertSession(db: Database, userId: String, deviceId: Int?, revokedAt: Long? = null): String {
        val sessionId = "session-${UUID.randomUUID()}"
        transaction(db) {
            AuthSessions.insert {
                it[AuthSessions.id] = sessionId
                it[AuthSessions.userId] = userId
                it[AuthSessions.signalDeviceId] = deviceId
                it[AuthSessions.revokedAt] = revokedAt
                it[AuthSessions.createdAt] = 10L
                it[AuthSessions.updatedAt] = 10L
            }
        }
        return sessionId
    }

    private fun insertIdentityKey(db: Database, userId: String, deviceId: Int, keyData: String) {
        transaction(db) {
            SignalKeys.insert {
                it[SignalKeys.id] = "ik-${UUID.randomUUID()}"
                it[SignalKeys.userId] = userId
                it[SignalKeys.deviceId] = deviceId
                it[SignalKeys.keyType] = "identity_key"
                it[SignalKeys.keyData] = keyData
                it[SignalKeys.createdAt] = 10L
            }
        }
    }

    private fun insertFullBundle(db: Database, userId: String, deviceId: Int, identityKey: String) {
        insertIdentityKey(db, userId, deviceId, identityKey)
        transaction(db) {
            mapOf(
                "registration_id" to (1000 + deviceId).toString(),
                "signed_pre_key" to newPublicKey(),
                "signed_pre_key_signature" to Base64.getEncoder().encodeToString(ByteArray(64)),
            ).forEach { (type, value) ->
                SignalKeys.insert {
                    it[SignalKeys.id] = "$type-${UUID.randomUUID()}"
                    it[SignalKeys.userId] = userId
                    it[SignalKeys.deviceId] = deviceId
                    it[SignalKeys.keyType] = type
                    it[SignalKeys.keyData] = value
                    it[SignalKeys.createdAt] = 10L
                }
            }
        }
    }

    private fun insertChat(db: Database, chatId: String): String {
        transaction(db) {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = false
                it[Chats.chatType] = "DIRECT"
            }
        }
        return chatId
    }

    private fun insertMessage(db: Database, chatId: String, messageId: String): String {
        transaction(db) {
            MessagingV2Messages.insert {
                it[id] = messageId
                it[conversationId] = chatId
                it[senderUserId] = USER_ID
                it[senderDeviceId] = 1
                it[kind] = "DATA"
                it[recordClass] = "MESSAGE"
                it[clientTimestamp] = 10L
                it[serverTimestamp] = 10L
                it[requestDigest] = "digest-$messageId"
            }
        }
        return messageId
    }

    private fun insertEnvelope(db: Database, id: String, messageId: String, recipientUserId: String, recipientDeviceId: Int) {
        transaction(db) {
            MessagingV2Envelopes.insert {
                it[MessagingV2Envelopes.id] = id
                it[MessagingV2Envelopes.messageId] = messageId
                it[MessagingV2Envelopes.recipientUserId] = recipientUserId
                it[MessagingV2Envelopes.recipientDeviceId] = recipientDeviceId
                it[ciphertextType] = "PREKEY"
                it[ciphertext] = "cipher-$id"
                it[serverTimestamp] = 10L
            }
        }
    }

    private fun newPublicKey(): String =
        Base64.getEncoder().encodeToString(Curve.generateKeyPair().publicKey.serialize())

    private companion object {
        const val USER_ID = "device-behavior-user"
        const val OTHER_USER_ID = "device-behavior-other"
        val PASSWORD_HASH: String = BCrypt.withDefaults().hashToString(4, "password123".toCharArray())
        val counter = AtomicInteger()
    }
}
