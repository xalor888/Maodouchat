package com.maodouchat.server

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.auth.JwtSignatureVerifications
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.plugins.AuthorizationHeaderParses
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRateLimit
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 每请求只验一次签（回归守卫）。
 *
 * 背景：限流在 `Plugins` 阶段就要按 JWT subject 分桶，而 `authenticate { }` 在路由解析
 * 阶段又验一次，于是同一请求做了两次 HMAC-SHA256（上轮 JFR 里验签占 12%）。修法是
 * 限流器把验签结果挂到 call 上，access token provider 直接复用。
 *
 * 这里钉住的是**次数**而不是耗时：`JwtSignatureVerifications` 在 `JwtConfig.verifier`
 * 内计数，限流器、access provider、管理员 provider 都经过它。改造前一条带合法 token
 * 的请求 delta = 2，改造后 delta = 1。
 */
class JwtSingleVerificationRouteTest {

    private class Tokens(val user: String, val admin: String, val revokedSession: String, val expired: String)

    @Test
    fun `authenticated api request verifies the access token exactly once`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val before = JwtSignatureVerifications.count()
        val response = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.user}")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(
            1L,
            JwtSignatureVerifications.count() - before,
            "限流器验过的签必须被 authenticate 复用：同一请求只允许一次 HMAC",
        )
    }

    @Test
    fun `authenticated api request parses the Authorization header only once`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val before = AuthorizationHeaderParses.count()
        val response = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.user}")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(
            0L,
            AuthorizationHeaderParses.count() - before,
            "限流器已按 Bearer+token68 口径解析过头，authenticate 不得再跑 parseAuthorizationHeader",
        )
    }

    @Test
    fun `routes outside the rate-limit intercept still parse the header exactly once`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val before = AuthorizationHeaderParses.count()
        val response = client.get("/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.user}")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(
            1L,
            AuthorizationHeaderParses.count() - before,
            "没有限流缓存兜底时必须自己解析一次（且只有一次）",
        )
    }

    @Test
    fun `requests without credentials never verify a token and still return the same 401`() = testApplication {
        application { moduleUnderTest() }
        startApplication()

        val before = JwtSignatureVerifications.count()
        val response = client.get("/api/ping")
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("Token 无效或已过期", errorMessage(response.bodyAsText()))
        assertEquals(0L, JwtSignatureVerifications.count() - before)
    }

    @Test
    fun `tampered token is rejected with the same 401 body`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val response = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.user}x")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("Token 无效或已过期", errorMessage(response.bodyAsText()))
    }

    @Test
    fun `expired token is rejected`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val response = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.expired}")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("Token 无效或已过期", errorMessage(response.bodyAsText()))
    }

    @Test
    fun `signature valid but session revoked is rejected without a second verification`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val before = JwtSignatureVerifications.count()
        val response = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.revokedSession}")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertEquals("Token 无效或已过期", errorMessage(response.bodyAsText()))
        assertEquals(
            1L,
            JwtSignatureVerifications.count() - before,
            "签名有效但会话吊销：复用验签结果后仍只允许一次 HMAC",
        )
    }

    @Test
    fun `multi provider route keeps working for user and admin tokens`() = testApplication {
        lateinit var tokens: Tokens
        application { tokens = moduleUnderTest() }
        startApplication()

        val user = client.get("/api/ping-multi") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.user}")
        }
        assertEquals(HttpStatusCode.OK, user.status)

        val admin = client.get("/api/ping-multi") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.admin}")
        }
        assertEquals(HttpStatusCode.OK, admin.status, "auth-jwt 失败后必须回退到 admin-jwt")

        val adminOnUserRoute = client.get("/api/ping") {
            header(HttpHeaders.Authorization, "Bearer ${tokens.admin}")
        }
        assertEquals(HttpStatusCode.Unauthorized, adminOnUserRoute.status)
        assertEquals("Token 无效或已过期", errorMessage(adminOnUserRoute.bodyAsText()))
    }

    private fun errorMessage(body: String): String =
        (Json.parseToJsonElement(body) as JsonObject).getValue("error").let { (it as JsonPrimitive).content }

    private fun Application.moduleUnderTest(): Tokens {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:jwt-single-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        UserRepository().createDefaultUsers()

        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRateLimit()
        routing {
            authenticate("auth-jwt") {
                get("/api/ping") { call.respondText("ok") }
            }
            // 非 /api 前缀：限流拦截会跳过，用来钉住 provider 的兜底解析路径。
            authenticate("auth-jwt") {
                get("/ping") { call.respondText("ok") }
            }
            authenticate("auth-jwt", "admin-jwt") {
                get("/api/ping-multi") { call.respondText("ok") }
            }
        }

        val (version, sessionId) = runBlocking {
            serverTransaction {
                val version = Users.selectAll()
                    .where { Users.id eq "u1" }
                    .first()[Users.accessTokenVersion]
                val sessionId = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                AuthSessions.insert {
                    it[id] = sessionId
                    it[userId] = "u1"
                    it[signalDeviceId] = null
                    it[createdAt] = now
                    it[updatedAt] = now
                    it[revokedAt] = null
                }
                version to sessionId
            }
        }
        return Tokens(
            user = JwtConfig.generateAccessToken("u1", version, sessionId).token,
            admin = JwtConfig.generateAdminToken("u1", version),
            revokedSession = JwtConfig.generateAccessToken("u1", version, "session-that-does-not-exist").token,
            expired = JWT.create()
                .withIssuer("maodouchat")
                .withSubject("u1")
                .withJWTId(UUID.randomUUID().toString())
                .withClaim("token_version", version)
                .withClaim("auth_session_id", sessionId)
                .withIssuedAt(Date(System.currentTimeMillis() - 120_000))
                .withExpiresAt(Date(System.currentTimeMillis() - 60_000))
                .sign(Algorithm.HMAC256(ServerConfig.jwtSecret)),
        )
    }
}
