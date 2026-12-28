package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.ModerationAuditLog
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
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
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 同槽身份不一致 → 会话被吊销 → 401 风暴的回归测试。
 *
 * ## 复现的失败模式
 *
 * 同一个账号下，某个设备槽位（deviceId）上已经有了一个 identity；另一枚登录会话
 * （或同一枚会话的另一份本地密钥库）带着另一个 identity 来上传密钥包。服务端把
 * 这判成身份不一致，吊销整枚 auth session 及其全部 refresh token；客户端下一次
 * refresh 被拒（`InvalidToken`）→ 客户端 purge 整个会话 → 之后所有请求都是 401。
 *
 * 一次事件打死共享会话，后面全部连坐，这正是 CI 两设备 E2E 里随机红的那 9 个用例。
 *
 * ## 修复后的语义
 *
 * - 不一致一律检出 + 审计（`ACTION_MISMATCH`）；
 * - 服务端已有的 identity 绝不覆盖；
 * - 单次不一致不再吊销会话，也不清空已确认会话的槽位绑定；
 * - 同一会话连续 N 次不一致（中间没有一次成功上传）才吊销（防劫持）。
 */
class AuthSessionIdentityMismatchRevocationTest {

    private var database: Database? = null

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `another session publishing a different identity on an occupied slot must not kill the session`(): Unit = runBlocking {
        setupDb()
        val repo = SignalKeyRepository()
        val tokens = AuthTokenRepository()

        // 会话 A：先在 deviceId=1 上发布 identity K1。
        val sessionA = tokens.issueRefreshToken(USER_ID)
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, sessionA.sessionId, deviceId = 1, identity = newIdentity()),
        )

        // 会话 B：另一枚登录会话，带着另一个 identity 占用同一个 deviceId=1。
        val sessionB = tokens.issueRefreshToken(USER_ID)
        assertEquals(
            UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
            upload(repo, sessionB.sessionId, deviceId = 1, identity = newIdentity()),
        )

        // 修复前：会话 B 被吊销 → refresh 被拒 → 客户端 purge 会话 → 后续全部 401。
        val rotated = tokens.rotateIfEligible(sessionB.token)
        assertTrue(
            rotated is RotateRefreshResult.Success,
            "身份不一致不得吊销会话（否则 401 风暴），实际=$rotated",
        )
        transaction {
            val session = AuthSessions.selectAll().where { AuthSessions.id eq sessionB.sessionId }.single()
            assertNull(session[AuthSessions.revokedAt], "单次身份不一致不得吊销会话")
        }
    }

    @Test
    fun `a bound session publishing a different identity must not kill the session`(): Unit = runBlocking {
        setupDb()
        val repo = SignalKeyRepository()
        val tokens = AuthTokenRepository()

        val session = tokens.issueRefreshToken(USER_ID)
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, session.sessionId, deviceId = 1, identity = newIdentity()),
        )

        // 同一枚会话、同一槽位、另一个 identity（本地密钥库被重生成）。
        assertEquals(
            UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
            upload(repo, session.sessionId, deviceId = 1, identity = newIdentity()),
        )

        val rotated = tokens.rotateIfEligible(session.token)
        assertTrue(
            rotated is RotateRefreshResult.Success,
            "身份不一致不得吊销会话（否则 401 风暴），实际=$rotated",
        )
        transaction {
            val row = AuthSessions.selectAll().where { AuthSessions.id eq session.sessionId }.single()
            assertNull(row[AuthSessions.revokedAt], "单次身份不一致不得吊销会话")
            assertEquals(1, row[AuthSessions.signalDeviceId], "冲突不得清空已确认会话的槽位绑定")
        }
    }

    @Test
    fun `a bound session stays on its confirmed slot after a mismatch`(): Unit = runBlocking {
        setupDb()
        val repo = SignalKeyRepository()
        val tokens = AuthTokenRepository()

        val session = tokens.issueRefreshToken(USER_ID)
        val identity = newIdentity()
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, session.sessionId, deviceId = 1, identity = identity),
        )
        assertEquals(
            UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
            upload(repo, session.sessionId, deviceId = 1, identity = newIdentity()),
        )

        // 换槽请求必须被明确拒绝，并告知真实绑定槽位；不能把正常会话改绑到新槽位。
        assertEquals(
            UploadKeyPackageResult.SessionSlotMismatch(boundDeviceId = 1),
            upload(repo, session.sessionId, deviceId = 9, identity = identity),
        )
        // 原槽位上的正确 identity 仍可成功发布，会话一直可用。
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, session.sessionId, deviceId = 1, identity = identity),
        )
        val rotated = tokens.rotateIfEligible(session.token)
        assertTrue(rotated is RotateRefreshResult.Success, rotated.toString())
    }

    @Test
    fun `repeated mismatches on one session still revoke it`(): Unit = runBlocking {
        setupDb()
        val repo = SignalKeyRepository()
        val tokens = AuthTokenRepository()

        val session = tokens.issueRefreshToken(USER_ID)
        val first = newIdentity()
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, session.sessionId, deviceId = 1, identity = first),
        )

        repeat(MAX_CONSECUTIVE_MISMATCHES) { attempt ->
            assertEquals(
                UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
                upload(repo, session.sessionId, deviceId = 1, identity = newIdentity()),
                "第 ${attempt + 1} 次连续不一致",
            )
        }

        // 防劫持：连续撞同一个槽位 N 次 → 会话被吊销。
        val rotated = tokens.rotateIfEligible(session.token)
        assertTrue(
            rotated is InvalidToken,
            "连续 $MAX_CONSECUTIVE_MISMATCHES 次不一致后必须吊销会话，实际=$rotated",
        )
        transaction {
            val row = AuthSessions.selectAll().where { AuthSessions.id eq session.sessionId }.single()
            assertNotNull(row[AuthSessions.revokedAt], "连续不一致必须吊销会话")
        }
    }

    @Test
    fun `mismatch is still audited and the server identity is never overwritten`(): Unit = runBlocking {
        setupDb()
        val repo = SignalKeyRepository()
        val tokens = AuthTokenRepository()

        val session = tokens.issueRefreshToken(USER_ID)
        val published = newIdentity()
        assertEquals(
            UploadKeyPackageResult.UPLOADED,
            upload(repo, session.sessionId, deviceId = 1, identity = published),
        )

        val contender = newIdentity()
        assertEquals(
            UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH,
            upload(repo, session.sessionId, deviceId = 1, identity = contender),
        )

        transaction {
            val events = ModerationAuditLog.selectAll().where {
                ModerationAuditLog.action eq IdentitySecurityEventPolicy.ACTION_MISMATCH
            }.toList()
            assertEquals(1, events.size, "身份不一致必须留审计事件")
            assertEquals(USER_ID, events.single()[ModerationAuditLog.userId])

            // 服务端已有的 identity 绝不被覆盖。
            val stored = com.maodouchat.server.db.SignalKeys.selectAll().where {
                (com.maodouchat.server.db.SignalKeys.userId eq USER_ID) and
                    (com.maodouchat.server.db.SignalKeys.deviceId eq 1) and
                    (com.maodouchat.server.db.SignalKeys.keyType eq "identity_key")
            }.single()
            assertEquals(published.publicKey, stored[com.maodouchat.server.db.SignalKeys.keyData])
        }
    }

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:identity-mismatch-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[Users.id] = USER_ID
                it[Users.name] = "mismatch-test"
                it[Users.email] = "mismatch@example.test"
                it[Users.passwordHash] = "x"
            }
        }
    }

    private suspend fun upload(
        repository: SignalKeyRepository,
        sessionId: String,
        deviceId: Int,
        identity: IdentityMaterial,
    ): UploadKeyPackageResult {
        val signedPreKeyPair = Curve.generateKeyPair()
        val signature = Curve.calculateSignature(
            identity.privateKey,
            signedPreKeyPair.publicKey.serialize(),
        )
        return repository.uploadKeyPackage(
            userId = USER_ID,
            authSessionId = sessionId,
            deviceId = deviceId,
            identityKey = identity.publicKey,
            registrationId = 12_345,
            signedPreKeyId = 1,
            signedPreKey = Base64.getEncoder().encodeToString(signedPreKeyPair.publicKey.serialize()),
            signedPreKeySignature = Base64.getEncoder().encodeToString(signature),
            preKeys = emptyList(),
        )
    }

    private fun newIdentity(): IdentityMaterial {
        val pair = Curve.generateKeyPair()
        return IdentityMaterial(
            publicKey = Base64.getEncoder().encodeToString(pair.publicKey.serialize()),
            privateKey = pair.privateKey,
        )
    }

    private data class IdentityMaterial(
        val publicKey: String,
        val privateKey: ECPrivateKey,
    )

    private companion object {
        const val USER_ID = "identity-mismatch-user"

        /**
         * 连续身份不一致多少次才吊销会话。
         * 与 `IdentitySecurityEventPolicy.MAX_CONSECUTIVE_IDENTITY_MISMATCHES` 同值；
         * 这里写成本地常量，是为了让这条用例在修复前也能编译（修复前还没有那个常量），
         * 从而能拿到"修复前 = 红"的原文。
         */
        const val MAX_CONSECUTIVE_MISMATCHES = 3

        val counter = AtomicInteger()
    }
}
