package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.RefreshTokens
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * refresh 被拒的四种成因必须可区分。
 *
 * 此前四种成因都塌缩成同一个 `InvalidToken` + 一行 `refresh rejected: invalid_token`，
 * 于是「一次 401 → 客户端 purge 整个会话 → 后续全部 401」的 401 风暴无法定位：
 * 看服务端日志只知道"token 无效"，分不清是查不到 / 已消费 / 过期 / 会话被吊销。
 */
class AuthTokenRotationInvalidReasonTest {

    private var database: Database? = null

    @AfterEach
    fun tearDownDb() {
        database?.let { TransactionManager.closeAndUnregister(it) }
        database = null
    }

    @Test
    fun `unknown refresh token reports token not found`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val result = repo.rotateIfEligible("not-a-real-refresh-token")
        val invalid = assertIs<InvalidToken>(result, result.toString())
        assertEquals(InvalidTokenReason.TOKEN_NOT_FOUND, invalid.reason)
    }

    @Test
    fun `consumed refresh token with a dead session reports token already used`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val issued = repo.issueRefreshToken(USER_ID)
        val first = repo.rotateIfEligible(issued.token)
        assertIs<RotateRefreshResult.Success>(first, first.toString())
        // 反重放：复用旧 token → 整个会话被吊销 → 旧 token 再来一次必须是「已消费」而不是「查不到」。
        assertIs<SessionCompromised>(repo.rotateIfEligible(issued.token))
        val after = repo.rotateIfEligible(issued.token)
        val invalid = assertIs<InvalidToken>(after, after.toString())
        assertEquals(InvalidTokenReason.TOKEN_ALREADY_USED, invalid.reason)
        assertEquals(USER_ID, invalid.userId)
        assertEquals(issued.sessionId, invalid.sessionId)
    }

    @Test
    fun `expired refresh token reports token expired`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val issued = repo.issueRefreshToken(USER_ID)
        transaction {
            RefreshTokens.update({ RefreshTokens.tokenHash eq repo.hashToken(issued.token) }) {
                it[expiresAt] = System.currentTimeMillis() - 1_000L
            }
        }
        val result = repo.rotateIfEligible(issued.token)
        val invalid = assertIs<InvalidToken>(result, result.toString())
        assertEquals(InvalidTokenReason.TOKEN_EXPIRED, invalid.reason)
        assertEquals(USER_ID, invalid.userId)
    }

    @Test
    fun `revoked session reports session revoked`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val issued = repo.issueRefreshToken(USER_ID)
        transaction {
            AuthSessions.update({ AuthSessions.id eq issued.sessionId }) {
                it[revokedAt] = System.currentTimeMillis()
            }
        }
        val result = repo.rotateIfEligible(issued.token)
        val invalid = assertIs<InvalidToken>(result, result.toString())
        assertEquals(InvalidTokenReason.SESSION_REVOKED, invalid.reason)
        assertEquals(USER_ID, invalid.userId)
        assertEquals(issued.sessionId, invalid.sessionId)
    }

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:refresh-reason-${kotlin.random.Random.nextInt(1_000_000)}-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        database = Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[Users.id] = USER_ID
                it[Users.name] = "refresh-reason-test"
                it[Users.email] = "refresh-reason@example.test"
                it[Users.passwordHash] = "x"
            }
        }
    }

    private companion object {
        const val USER_ID = "refresh-reason-user"
        val counter = AtomicInteger()
    }
}
