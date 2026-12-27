package com.maodouchat.server.repository

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.PushTokens
import com.maodouchat.server.db.RefreshTokens
import com.maodouchat.server.db.RevokedAccessTokens
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.db.serverTransaction
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 覆盖 AuthToken 仓储簇其余入口的行为安全网：签发上限淘汰、版本号轮换原子撤销、
 * access token 吊销与请求头解析、会话查询/事务内批量计数、前缀吊销、过期清理。
 */
class AuthTokenBehaviorTest {

    init {
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
    }

    private var database: Database? = null

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `issueRefreshToken evicts oldest session beyond max active sessions and rejects inactive users`(): Unit = runBlocking {
        setupDb("u1", "u_deleted", "u_suspended")
        val now = System.currentTimeMillis()
        transaction {
            Users.update({ Users.id eq "u_deleted" }) { it[deletedAt] = now }
            Users.update({ Users.id eq "u_suspended" }) { it[suspendedUntil] = now + 60_000L }
        }
        val repo = AuthTokenRepository()
        assertFailsWith<InactiveAuthSessionException> { repo.issueRefreshToken("missing-user") }
        assertFailsWith<InactiveAuthSessionException> { repo.issueRefreshToken("u_deleted") }
        assertFailsWith<InactiveAuthSessionException> { repo.issueRefreshToken("u_suspended") }

        val issuedSessions = (0 until AuthTokenRepository.MAX_ACTIVE_SESSIONS + 1).map { index ->
            val issued = repo.issueRefreshToken("u1")
            transaction {
                AuthSessions.update({ AuthSessions.id eq issued.sessionId }) {
                    it[createdAt] = 1_000L + index
                }
            }
            issued
        }
        val oldest = issuedSessions.first()
        val newest = issuedSessions.last()

        transaction {
            val oldestSession = AuthSessions.selectAll().where { AuthSessions.id eq oldest.sessionId }.single()
            assertNotNull(oldestSession[AuthSessions.revokedAt])
            val oldestRefresh = RefreshTokens.selectAll().where {
                RefreshTokens.tokenHash eq repo.hashToken(oldest.token)
            }.single()
            assertNotNull(oldestRefresh[RefreshTokens.revokedAt])
            val newestSession = AuthSessions.selectAll().where { AuthSessions.id eq newest.sessionId }.single()
            assertNull(newestSession[AuthSessions.revokedAt])
        }
        assertEquals(AuthTokenRepository.MAX_ACTIVE_SESSIONS, repo.countActiveRefreshSessions("u1"))
        assertFailsWith<InactiveAuthSessionException> {
            repo.issueRefreshToken("u1", existingSessionId = oldest.sessionId)
        }
    }

    @Test
    fun `rotateAccessTokenVersion increments version and atomically revokes sessions refresh and push tokens`(): Unit = runBlocking {
        setupDb("u1")
        val repo = AuthTokenRepository()
        assertEquals(0L, repo.getAccessTokenVersion("missing-user"))
        assertEquals(0L, repo.rotateAccessTokenVersion("missing-user"))
        assertEquals(0L, repo.getAccessTokenVersion("u1"))

        val issued = repo.issueRefreshToken("u1")
        transaction {
            PushTokens.insert {
                it[userId] = "u1"
                it[deviceId] = "dev-1"
                it[authSessionId] = issued.sessionId
                it[token] = "P".repeat(64)
                it[platform] = "ANDROID"
                it[timezoneOffsetMinutes] = 0
                it[updatedAt] = System.currentTimeMillis()
            }
        }

        val nextVersion = repo.rotateAccessTokenVersion("u1")
        assertEquals(1L, nextVersion)
        assertEquals(1L, repo.getAccessTokenVersion("u1"))
        assertEquals(0, repo.countActiveRefreshSessions("u1"))
        transaction {
            val session = AuthSessions.selectAll().where { AuthSessions.id eq issued.sessionId }.single()
            assertNotNull(session[AuthSessions.revokedAt])
            val refresh = RefreshTokens.selectAll().where {
                RefreshTokens.tokenHash eq repo.hashToken(issued.token)
            }.single()
            assertNotNull(refresh[RefreshTokens.revokedAt])
            assertTrue(PushTokens.selectAll().where { PushTokens.userId eq "u1" }.empty())
        }
    }

    @Test
    fun `revokeAccessToken is idempotent and handles authorization header parsing`(): Unit = runBlocking {
        setupDb("u1")
        val repo = AuthTokenRepository()
        val access = JwtConfig.generateAccessToken(userId = "u1", tokenVersion = 0L, authSessionId = "s1").token
        val jwt = checkNotNull(JwtConfig.verifyToken(access))
        val tokenId = checkNotNull(jwt.id)

        assertFalse(repo.revokeAccessToken("not-a-jwt"))
        assertFalse(repo.revokeAccessTokenFromAuthorizationHeader(null))
        assertFalse(repo.revokeAccessTokenFromAuthorizationHeader("Basic abcdef"))
        assertFalse(repo.revokeAccessTokenFromAuthorizationHeader("Bearer   "))

        val expired = JWT.create()
            .withIssuer("maodouchat")
            .withJWTId(UUID.randomUUID().toString())
            .withSubject("u1")
            .withClaim("token_version", 0L)
            .withIssuedAt(Date(System.currentTimeMillis() - 120_000L))
            .withExpiresAt(Date(System.currentTimeMillis() - 1_000L))
            .sign(Algorithm.HMAC256(ServerConfig.jwtSecret))
        assertFalse(repo.revokeAccessToken(expired))

        assertTrue(repo.revokeAccessTokenFromAuthorizationHeader("  bearer   $access  "))
        assertTrue(repo.revokeAccessToken(access))
        assertFalse(repo.isAccessTokenAllowed(userId = "u1", tokenVersion = 0L, tokenId = tokenId))
        transaction {
            assertEquals(1L, RevokedAccessTokens.selectAll().where { RevokedAccessTokens.tokenId eq tokenId }.count())
        }
    }

    @Test
    fun `session queries filter revoked and expired rows and share in-tx batch count`(): Unit = runBlocking {
        setupDb("u1", "u2")
        val now = System.currentTimeMillis()
        val repo = AuthTokenRepository()
        val live = repo.issueRefreshToken("u1")
        val expired = repo.issueRefreshToken("u1")
        val revokedSession = repo.issueRefreshToken("u1")
        val revokedToken = repo.issueRefreshToken("u1")
        transaction {
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(live.token) }) {
                it[createdAt] = now - 100L
            }
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(expired.token) }) {
                it[createdAt] = now - 200L
                it[expiresAt] = now - 1_000L
            }
            AuthSessions.update({ AuthSessions.id eq revokedSession.sessionId }) {
                it[revokedAt] = now - 500L
            }
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(revokedSession.token) }) {
                it[createdAt] = now - 300L
            }
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(revokedToken.token) }) {
                it[createdAt] = now - 400L
                it[revokedAt] = now - 100L
            }
        }

        val activeOnly = repo.listActiveRefreshSessions("u1", includeRevoked = false)
        assertEquals(listOf(repo.hashToken(live.token).take(12)), activeOnly.map { it.tokenHashPrefix })

        val allRows = repo.listActiveRefreshSessions("u1", includeRevoked = true)
        assertEquals(4, allRows.size)
        assertEquals(
            listOf(live, expired, revokedSession, revokedToken).map { repo.hashToken(it.token).take(12) },
            allRows.map { it.tokenHashPrefix },
        )
        assertEquals(1, repo.countActiveRefreshSessions("u1"))
        val batchCounts = serverTransaction {
            repo.countActiveRefreshSessionsBatchInTx(listOf("u1", "u2"))
        }
        assertEquals(mapOf("u1" to 1, "u2" to 0), batchCounts)
    }

    @Test
    fun `revokeByHashPrefixWithSessions rejects short prefix counts multi-token sessions and revokes legacy rows`(): Unit = runBlocking {
        setupDb("u1")
        val now = System.currentTimeMillis()
        val repo = AuthTokenRepository()
        assertFalse(repo.revokeSession("", "s1"))
        assertFalse(repo.revokeSession("u1", " "))
        assertFalse(repo.revokeSession("u1", "missing-session"))

        val first = repo.issueRefreshToken("u1")
        val second = repo.issueRefreshToken("u1", existingSessionId = first.sessionId)
        val firstHash = repo.hashToken(first.token)

        val shortResult = repo.revokeByHashPrefixWithSessions("u1", firstHash.take(11))
        assertEquals(RevokeByPrefixResult(0, emptySet()), shortResult)
        assertEquals(2, repo.countActiveRefreshSessions("u1"))

        val multiResult = repo.revokeByHashPrefixWithSessions("u1", firstHash.take(12).uppercase())
        assertEquals(setOf(first.sessionId), multiResult.sessionIds)
        // 返回值统计「受影响的会话行 + refresh token 行」（1 个会话 + 2 条 refresh token = 3）。
        assertEquals(3, multiResult.count)
        transaction {
            val secondRow = RefreshTokens.selectAll().where {
                RefreshTokens.tokenHash eq repo.hashToken(second.token)
            }.single()
            assertNotNull(secondRow[RefreshTokens.revokedAt])
        }

        val legacyHash = "abcdef123456".padEnd(64, '0')
        transaction {
            RefreshTokens.insert {
                it[tokenHash] = legacyHash
                it[userId] = "u1"
                it[sessionId] = ""
                it[createdAt] = now
                it[expiresAt] = now + 60_000L
                it[revokedAt] = null
            }
        }
        val legacyResult = repo.revokeByHashPrefixWithSessions("u1", legacyHash.take(12))
        assertEquals(RevokeByPrefixResult(1, emptySet()), legacyResult)
        transaction {
            val legacyRow = RefreshTokens.selectAll().where { RefreshTokens.tokenHash eq legacyHash }.single()
            assertNotNull(legacyRow[RefreshTokens.revokedAt])
        }
    }

    @Test
    fun `deleteExpired revokes dead sessions keeps replaced sessions and prunes only aged revoked rows`(): Unit = runBlocking {
        setupDb("u1")
        val now = 1_000_000_000_000L
        val repo = AuthTokenRepository()
        val deadSession = repo.issueRefreshToken("u1")
        val replacedSession = repo.issueRefreshToken("u1")
        val replacedLive = repo.issueRefreshToken("u1", existingSessionId = replacedSession.sessionId)
        val agedSessionId = "aged-revoked-session"
        val recentSessionId = "recent-revoked-session"

        transaction {
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(deadSession.token) }) {
                it[expiresAt] = now - 10L
            }
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(replacedSession.token) }) {
                it[expiresAt] = now - 10L
            }
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(replacedLive.token) }) {
                it[expiresAt] = now + 60_000L
            }
            AuthSessions.insert {
                it[id] = agedSessionId
                it[userId] = "u1"
                it[createdAt] = now - AuthTokenRepository.SESSION_ROW_RETENTION_MS - 10_000L
                it[updatedAt] = now - AuthTokenRepository.SESSION_ROW_RETENTION_MS - 10_000L
                it[revokedAt] = now - AuthTokenRepository.SESSION_ROW_RETENTION_MS - 1L
            }
            AuthSessions.insert {
                it[id] = recentSessionId
                it[userId] = "u1"
                it[createdAt] = now - 10_000L
                it[updatedAt] = now - 10_000L
                it[revokedAt] = now - 1_000L
            }
            RevokedAccessTokens.insert {
                it[tokenId] = "expired-jti"
                it[userId] = "u1"
                it[expiresAt] = now - 1L
                it[revokedAt] = now - 5_000L
            }
            RevokedAccessTokens.insert {
                it[tokenId] = "live-jti"
                it[userId] = "u1"
                it[expiresAt] = now + 60_000L
                it[revokedAt] = now - 5_000L
            }
        }

        val deletedCount = repo.deleteExpired(now)
        assertEquals(2, deletedCount)
        transaction {
            val deadRow = AuthSessions.selectAll().where { AuthSessions.id eq deadSession.sessionId }.single()
            assertNotNull(deadRow[AuthSessions.revokedAt])
            val replacedRow = AuthSessions.selectAll().where { AuthSessions.id eq replacedSession.sessionId }.single()
            assertNull(replacedRow[AuthSessions.revokedAt])
            assertTrue(AuthSessions.selectAll().where { AuthSessions.id eq agedSessionId }.empty())
            assertEquals(1L, AuthSessions.selectAll().where { AuthSessions.id eq recentSessionId }.count())
            assertTrue(RevokedAccessTokens.selectAll().where { RevokedAccessTokens.tokenId eq "expired-jti" }.empty())
            assertEquals(1L, RevokedAccessTokens.selectAll().where { RevokedAccessTokens.tokenId eq "live-jti" }.count())
            assertEquals(
                1L,
                RefreshTokens.selectAll().where { RefreshTokens.tokenHash eq repo.hashToken(replacedLive.token) }.count(),
            )
        }
    }

    private fun setupDb(vararg userIds: String) {
        val dbUrl =
            "jdbc:h2:mem:auth-behavior-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            userIds.forEach { userId ->
                Users.insert {
                    it[id] = userId
                    it[name] = userId
                    it[email] = "$userId@test.local"
                    it[passwordHash] = "x"
                }
            }
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
