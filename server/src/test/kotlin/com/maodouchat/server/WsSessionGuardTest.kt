package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.RevokedAccessTokens
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.WS_EXPIRED_AUTH_RETRY_MS
import com.maodouchat.server.plugins.WS_IDLE_AUTH_RECHECK_MS
import com.maodouchat.server.plugins.wsAuthWatchdogDelayMs
import com.maodouchat.server.plugins.wsCloseReason
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.WsSessionVerdict
import com.maodouchat.server.repository.checkWsSession
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.repository.UserRepository
import io.ktor.websocket.CloseReason
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * WS watchdog 复检：一条查询给出「能否继续 + 关闭原因」，并与改造前文案/关闭码逐字一致。
 *
 * 关键不变量：历史封禁已过期（suspendedUntil 非 0 但 < now）的用户，在版本不符/踢线时
 * 必须报「会话已失效」，`getSuspendedUntil` 会把过期值归一成 0，合并查询也必须跟 now 比较。
 */
class WsSessionGuardTest {

    private val repo = AuthTokenRepository()
    private val sessionId = "sess-${UUID.randomUUID()}"
    private val accessJti = "jti-${UUID.randomUUID()}"
    private var now = System.currentTimeMillis()

    @BeforeTest
    fun setUp() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:ws-guard-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        UserRepository().createDefaultUsers()
        transaction {
            AuthSessions.insert {
                it[id] = sessionId
                it[userId] = "u1"
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
    }

    private fun guard(
        version: Long = 0L,
        session: String? = sessionId,
        expiresAt: Long = now + 60_000L,
    ) = runBlocking {
        repo.checkWsSession("u1", version, accessJti, session, expiresAt, now)
    }

    @Test
    fun `healthy session is allowed`() {
        assertEquals(WsSessionVerdict.ALLOWED, guard().verdict)
    }

    @Test
    fun `expired access token closes with recoverable code and original copy`() {
        val result = guard(expiresAt = now - 1L)
        assertEquals(WsSessionVerdict.EXPIRED, result.verdict)
        val close = wsCloseReason(result)
        assertEquals(CloseReason.Codes.TRY_AGAIN_LATER.code, close.code)
        assertEquals("会话已过期", close.message)
    }

    @Test
    fun `deleted account closes with permanent code and original copy`() {
        transaction { Users.update({ Users.id eq "u1" }) { it[deletedAt] = now - 10L } }
        val result = guard()
        assertEquals(WsSessionVerdict.ACCOUNT_DELETED, result.verdict)
        val close = wsCloseReason(result)
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, close.code)
        assertEquals("账号已注销", close.message)
    }

    @Test
    fun `active suspension reports remaining time`() {
        val until = now + 30L * 60_000L
        transaction { Users.update({ Users.id eq "u1" }) { it[suspendedUntil] = until } }
        val result = guard()
        assertEquals(WsSessionVerdict.SUSPENDED, result.verdict)
        assertEquals(until, result.suspendedUntil)
        val close = wsCloseReason(result)
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, close.code)
        assertTrue(Regex("^账号已被临时封禁，约 (29|30|31) 分钟后恢复$").matches(close.message), close.message)
    }

    @Test
    fun `stale suspension in the past is not reported as a ban`() {
        transaction { Users.update({ Users.id eq "u1" }) { it[suspendedUntil] = now - 86_400_000L } }
        val result = guard(version = 99L)
        assertEquals(WsSessionVerdict.INVALID, result.verdict)
        val close = wsCloseReason(result)
        assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, close.code)
        assertEquals("会话已失效", close.message)
    }

    @Test
    fun `revoked token and revoked session are invalid`() {
        transaction {
            RevokedAccessTokens.insert {
                it[RevokedAccessTokens.tokenId] = accessJti
                it[userId] = "u1"
                it[expiresAt] = now + 60_000L
                it[revokedAt] = now
            }
        }
        assertEquals(WsSessionVerdict.INVALID, guard().verdict)

        transaction { AuthSessions.update({ AuthSessions.id eq sessionId }) { it[revokedAt] = now } }
        assertEquals(WsSessionVerdict.INVALID, guard().verdict)
    }

    @Test
    fun `missing user and missing session are rejected`() {
        assertEquals(WsSessionVerdict.INVALID, guard(session = "no-such-session").verdict)
        val missingUser = runBlocking {
            repo.checkWsSession("u404", 0L, accessJti, sessionId, now + 60_000L, now)
        }
        assertEquals(WsSessionVerdict.ACCOUNT_DELETED, missingUser.verdict)
    }

    @Test
    fun `watchdog delay uses short retry when expired and min remaining when active`() {
        val base = 1_000_000L
        // 未过期：取 min(剩余, 5min)
        assertEquals(12_345L, wsAuthWatchdogDelayMs(accessExpiresAtMs = base + 12_345L, nowMs = base))
        assertEquals(WS_IDLE_AUTH_RECHECK_MS, wsAuthWatchdogDelayMs(accessExpiresAtMs = base + 900_000L, nowMs = base))
        assertEquals(WS_IDLE_AUTH_RECHECK_MS, wsAuthWatchdogDelayMs(accessExpiresAtMs = 0L, nowMs = base))
        assertEquals(0L, wsAuthWatchdogDelayMs(accessExpiresAtMs = base + 12_345L, nowMs = base, afterCheck = true))
        assertEquals(0L, wsAuthWatchdogDelayMs(accessExpiresAtMs = 0L, nowMs = base, afterCheck = true))

        // 已过期：复检后（无论瞬时 DB 异常或宽限放行）使用短间隔重试，避免睡 5min
        assertEquals(WS_EXPIRED_AUTH_RETRY_MS, wsAuthWatchdogDelayMs(accessExpiresAtMs = base, nowMs = base, afterCheck = true))
        assertEquals(WS_EXPIRED_AUTH_RETRY_MS, wsAuthWatchdogDelayMs(accessExpiresAtMs = base - 1L, nowMs = base, afterCheck = true))
        assertTrue(WS_EXPIRED_AUTH_RETRY_MS < WS_IDLE_AUTH_RECHECK_MS)
    }
}
