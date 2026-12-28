package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.service.IdentitySecurityEventPolicy
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.signal.libsignal.protocol.ecc.Curve
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SignalKeyBehaviorTest {

    private val databases = mutableListOf<Database>()

    @AfterEach
    fun tearDown() {
        databases.asReversed().forEach { db -> TransactionManager.closeAndUnregister(db) }
        databases.clear()
    }

    @Test
    fun `identity and signed pre-key stores read stored keys and handle missing or malformed rows`(): Unit = runBlocking {
        val db = connectDb("signal-key-behavior-stores")
        seedUser(db, USER_ID)
        val repository = SignalKeyRepository()
        val identity = newIdentity()
        val spk = Curve.generateKeyPair()
        val spkPub = encodedPublicKey(spk)
        val spkSig = sign(identity.privateKey, spk.publicKey.serialize())
        val sessionId = insertSession(db, USER_ID, deviceId = null)

        assertNull(repository.getIdentityKey(USER_ID, 1))
        assertNull(repository.getDeviceId(USER_ID, 1))
        assertNull(repository.signedPreKeyStore.getSignedPreKey(USER_ID, 1))
        assertNull(repository.signedPreKeyStore.getSignedPreKeySignature(USER_ID, 1))

        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            repository.uploadKeyPackage(
                userId = USER_ID,
                authSessionId = sessionId,
                deviceId = 1,
                identityKey = identity.publicKey,
                registrationId = 2048,
                signedPreKeyId = 11,
                signedPreKey = spkPub,
                signedPreKeySignature = spkSig,
                preKeys = emptyList(),
                deviceName = "Primary",
            ),
        )

        assertEquals(identity.publicKey, repository.getIdentityKey(USER_ID, 1))
        assertEquals(1, repository.getDeviceId(USER_ID, 1))
        assertEquals(KeyData(11, spkPub), repository.signedPreKeyStore.getSignedPreKey(USER_ID, 1))
        assertEquals(spkSig, repository.signedPreKeyStore.getSignedPreKeySignature(USER_ID, 1))

        transaction(db) {
            upsertSingleKeyInTx(USER_ID, 2, KEY_TYPE_DEVICE_ID, "not-an-int")
            SignalKeys.insert {
                it[id] = "spk-null-id-${UUID.randomUUID()}"
                it[userId] = USER_ID
                it[deviceId] = 2
                it[keyType] = KEY_TYPE_SIGNED_PRE_KEY
                it[keyData] = spkPub
                it[keyId] = null
                it[createdAt] = 10L
            }
        }
        assertNull(repository.identityKeyStore.getDeviceId(USER_ID, 2))
        assertNull(repository.signedPreKeyStore.getSignedPreKey(USER_ID, 2))
    }

    @Test
    fun `getBundle enforces confirmation, required fields, peek, consume, and omit flags`(): Unit = runBlocking {
        val db = connectDb("signal-key-behavior-bundle")
        seedUser(db, USER_ID)
        val repository = SignalKeyRepository()
        val primarySession = insertSession(db, USER_ID, deviceId = null)
        val pendingSession = insertSession(db, USER_ID, deviceId = null)
        val primaryIdentity = newIdentity()
        val primarySpk = Curve.generateKeyPair()
        val primarySpkSig = sign(primaryIdentity.privateKey, primarySpk.publicKey.serialize())
        val oneTime = Curve.generateKeyPair()
        val pendingOneTime = Curve.generateKeyPair()

        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(
                repository,
                primarySession,
                deviceId = 1,
                identity = primaryIdentity,
                spk = primarySpk,
                spkSignature = primarySpkSig,
                preKeys = listOf(PreKeyUpload(101, encodedPublicKey(oneTime))),
            ),
        )
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repository, pendingSession, deviceId = 2, identity = newIdentity(), preKeys = listOf(PreKeyUpload(202, encodedPublicKey(pendingOneTime)))),
        )

        assertNull(repository.getBundle(USER_ID, deviceId = 2, consumeOneTimePreKey = true))
        assertEquals(202, repository.preKeyStore.peekPreKey(USER_ID, deviceId = 2)?.keyId)

        val omitted = repository.getBundle(USER_ID, deviceId = 1, consumeOneTimePreKey = true, includeOneTimePreKey = false)
        assertNotNull(omitted)
        assertNull(omitted.preKeyId)
        assertNull(omitted.preKey)
        assertEquals(101, repository.preKeyStore.peekPreKey(USER_ID, deviceId = 1)?.keyId)

        val peeked = repository.getBundle(USER_ID, deviceId = 1, consumeOneTimePreKey = false, includeOneTimePreKey = true)
        assertNotNull(peeked)
        assertEquals(101, peeked.preKeyId)
        assertEquals(encodedPublicKey(oneTime), peeked.preKey)
        assertEquals(primaryIdentity.publicKey, peeked.identityKey)
        assertEquals(encodedPublicKey(primarySpk), peeked.signedPreKey)
        assertEquals(primarySpkSig, peeked.signedPreKeySignature)

        val consumed = repository.getBundle(USER_ID, deviceId = 1, consumeOneTimePreKey = true, includeOneTimePreKey = true)
        assertEquals(101, consumed?.preKeyId)

        val afterConsume = repository.getBundle(USER_ID, deviceId = 1, consumeOneTimePreKey = true, includeOneTimePreKey = true)
        assertNotNull(afterConsume)
        assertNull(afterConsume.preKeyId)
        assertNull(afterConsume.preKey)
        assertEquals(primaryIdentity.publicKey, afterConsume.identityKey)

        transaction(db) {
            SignalKeys.deleteWhere {
                (SignalKeys.userId eq USER_ID) and
                    (SignalKeys.deviceId eq 1) and
                    (SignalKeys.keyType eq KEY_TYPE_DEVICE_ID)
            }
        }
        assertEquals(1, repository.getBundle(USER_ID, deviceId = 1, includeOneTimePreKey = false)?.deviceId)

        transaction(db) {
            SignalKeys.deleteWhere {
                (SignalKeys.userId eq USER_ID) and
                    (SignalKeys.deviceId eq 1) and
                    (SignalKeys.keyType eq KEY_TYPE_SIGNED_PRE_KEY_SIGNATURE)
            }
        }
        assertNull(repository.getBundle(USER_ID, deviceId = 1))
    }

    @Test
    fun `uploadKeyPackage rejects invalid inputs, audits first publish, rotates SPK, and resets mismatch count`(): Unit = runBlocking {
        val db = connectDb("signal-key-behavior-upload")
        seedUser(db, USER_ID)
        val repository = SignalKeyRepository()
        val sessionId = insertSession(db, USER_ID, deviceId = null)
        val identity = newIdentity()
        val firstSpk = Curve.generateKeyPair()
        val secondSpk = Curve.generateKeyPair()
        val badSig = Base64.getEncoder().encodeToString(ByteArray(64))

        assertEquals(
            UploadKeyPackageResult.INVALID_SIGNATURE,
            repository.uploadKeyPackage(
                userId = USER_ID,
                authSessionId = sessionId,
                deviceId = 1,
                identityKey = identity.publicKey,
                registrationId = 3001,
                signedPreKeyId = 1,
                signedPreKey = encodedPublicKey(firstSpk),
                signedPreKeySignature = badSig,
                preKeys = emptyList(),
            ),
        )
        assertEquals(
            UploadKeyPackageResult.SESSION_REVOKED,
            upload(repository, sessionId, deviceId = 1, identity = identity, targetUserId = "missing-user"),
        )
        transaction(db) {
            assertEquals(0L, SignalKeys.selectAll().count())
            assertEquals(0L, SignalDevices.selectAll().count())
        }

        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repository, sessionId, deviceId = 1, identity = identity, spk = firstSpk, spkId = 10),
        )
        assertEquals(
            UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
            upload(repository, sessionId, deviceId = 1, identity = newIdentity(), spk = secondSpk, spkId = 11),
        )
        assertEquals(1, authSessionMismatchCount(db, sessionId))

        val secondSig = sign(identity.privateKey, secondSpk.publicKey.serialize())
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(
                repository,
                sessionId,
                deviceId = 1,
                identity = identity,
                spk = secondSpk,
                spkId = 12,
                spkSignature = secondSig,
            ),
        )

        assertEquals(0, authSessionMismatchCount(db, sessionId))
        assertEquals(KeyData(12, encodedPublicKey(secondSpk)), repository.signedPreKeyStore.getSignedPreKey(USER_ID, 1))
        assertEquals(secondSig, repository.signedPreKeyStore.getSignedPreKeySignature(USER_ID, 1))
        transaction(db) {
            val spkCount = SignalKeys.selectAll().where {
                (SignalKeys.userId eq USER_ID) and
                    (SignalKeys.deviceId eq 1) and
                    (SignalKeys.keyType eq KEY_TYPE_SIGNED_PRE_KEY)
            }.count()
            assertEquals(1L, spkCount)
            val publishedAudits = ModerationAuditLog.selectAll().where {
                (ModerationAuditLog.userId eq USER_ID) and
                    (ModerationAuditLog.action eq IdentitySecurityEventPolicy.ACTION_PUBLISHED)
            }.count()
            assertEquals(1L, publishedAudits)
        }
    }

    @Test
    fun `signal key stores follow newly connected database across serverTransaction calls`(): Unit = runBlocking {
        val firstDb = connectDb("signal-key-db-first")
        seedUser(firstDb, USER_ID)
        val firstSession = insertSession(firstDb, USER_ID, deviceId = null)
        val firstIdentity = newIdentity()
        val repository = SignalKeyRepository()

        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(
                repository,
                firstSession,
                deviceId = 1,
                identity = firstIdentity,
                preKeys = listOf(PreKeyUpload(501, encodedPublicKey(Curve.generateKeyPair()))),
            ),
        )
        assertEquals(firstIdentity.publicKey, repository.getIdentityKey(USER_ID, 1))
        assertEquals(501, repository.preKeyStore.peekPreKey(USER_ID, 1)?.keyId)

        val secondDb = connectDb("signal-key-db-second")
        seedUser(secondDb, USER_ID)
        assertNull(repository.getIdentityKey(USER_ID, 1))
        assertNull(repository.signedPreKeyStore.getSignedPreKey(USER_ID, 1))
        assertNull(repository.preKeyStore.peekPreKey(USER_ID, 1))
        assertNull(repository.getBundle(USER_ID, 1))

        val secondSession = insertSession(secondDb, USER_ID, deviceId = null)
        val secondIdentity = newIdentity()
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repository, secondSession, deviceId = 2, identity = secondIdentity),
        )
        assertEquals(secondIdentity.publicKey, repository.getIdentityKey(USER_ID, 2))
        val firstDbDevices = transaction(firstDb) {
            SignalDevices.selectAll()
                .where { SignalDevices.userId eq USER_ID }
                .map { row -> row[SignalDevices.deviceId] }
        }
        val secondDbDevices = transaction(secondDb) {
            SignalDevices.selectAll()
                .where { SignalDevices.userId eq USER_ID }
                .map { row -> row[SignalDevices.deviceId] }
        }
        assertEquals(listOf(1), firstDbDevices)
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
                it[Users.passwordHash] = "x"
            }
        }
    }

    private fun insertSession(db: Database, userId: String, deviceId: Int?): String {
        val sessionId = "session-${UUID.randomUUID()}"
        transaction(db) {
            AuthSessions.insert {
                it[AuthSessions.id] = sessionId
                it[AuthSessions.userId] = userId
                it[AuthSessions.signalDeviceId] = deviceId
                it[AuthSessions.createdAt] = 10L
                it[AuthSessions.updatedAt] = 10L
            }
        }
        return sessionId
    }

    private fun authSessionMismatchCount(db: Database, sessionId: String): Int = transaction(db) {
        AuthSessions.selectAll()
            .where { AuthSessions.id eq sessionId }
            .single()[AuthSessions.identityMismatchCount]
    }

    private suspend fun upload(
        repository: SignalKeyRepository,
        sessionId: String,
        deviceId: Int,
        identity: IdentityMaterial,
        spk: org.signal.libsignal.protocol.ecc.ECKeyPair = Curve.generateKeyPair(),
        spkId: Int = 1,
        spkSignature: String = sign(identity.privateKey, spk.publicKey.serialize()),
        preKeys: List<PreKeyUpload> = emptyList(),
        targetUserId: String = USER_ID,
    ): UploadKeyPackageResult = repository.uploadKeyPackage(
        userId = targetUserId,
        authSessionId = sessionId,
        deviceId = deviceId,
        identityKey = identity.publicKey,
        registrationId = 12_345,
        signedPreKeyId = spkId,
        signedPreKey = encodedPublicKey(spk),
        signedPreKeySignature = spkSignature,
        preKeys = preKeys,
    )

    private fun sign(privateKey: ECPrivateKey, payload: ByteArray): String =
        Base64.getEncoder().encodeToString(Curve.calculateSignature(privateKey, payload))

    private fun encodedPublicKey(pair: org.signal.libsignal.protocol.ecc.ECKeyPair): String =
        Base64.getEncoder().encodeToString(pair.publicKey.serialize())

    private fun newIdentity(): IdentityMaterial {
        val pair = Curve.generateKeyPair()
        return IdentityMaterial(
            publicKey = encodedPublicKey(pair),
            privateKey = pair.privateKey,
        )
    }

    private data class IdentityMaterial(
        val publicKey: String,
        val privateKey: ECPrivateKey,
    )

    private companion object {
        const val USER_ID = "signal-key-behavior-user"
        val counter = AtomicInteger()
    }
}
