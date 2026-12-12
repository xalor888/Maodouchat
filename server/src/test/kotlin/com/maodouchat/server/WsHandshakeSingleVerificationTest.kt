package com.maodouchat.server

import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.auth.JwtSignatureVerifications
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRateLimit
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `/ws` 握手每连接只验一次签。
 *
 * 与 [JwtSingleVerificationRouteTest] 同一类问题：限流插件（`Plugins` 阶段）为了按用户
 * 分桶先验一次 Bearer，`webSocket("/ws")` 处理器里又调 `JwtConfig.verifyToken` 验一次。
 * HTTP 请求上轮已改成复用，握手这条路径还留着两次 HMAC-SHA256。
 *
 * 这里钉住次数：一次合法握手 `JwtSignatureVerifications` 的 delta 必须恰好为 1。
 */
class WsHandshakeSingleVerificationTest {

    @Test
    fun `websocket handshake verifies the access token exactly once`() = testApplication {
        var token = ""
        application { token = moduleUnderTest() }
        startApplication()
        val wsClient = createClient { install(WebSockets) }

        val before = JwtSignatureVerifications.count()
        wsClient.webSocket(request = {
            url("/ws")
            header(HttpHeaders.Authorization, "Bearer $token")
        }) {
            // 握手完成即返回；不在连接上发任何帧。
        }
        assertEquals(
            1L,
            JwtSignatureVerifications.count() - before,
            "限流器验过的签必须被 /ws 握手复用：一次合法握手只允许一次 HMAC",
        )
    }

    @Test
    fun `websocket handshake without credentials never verifies a token`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val wsClient = createClient { install(WebSockets) }

        val before = JwtSignatureVerifications.count()
        var rejected = false
        try {
            wsClient.webSocket(request = { url("/ws") }) {
                // 服务端会在握手后立即用 1008 关闭。
            }
        } catch (_: Exception) {
            rejected = true
        }
        assertEquals(0L, JwtSignatureVerifications.count() - before)
        // 未带凭证要么被客户端库判为失败，要么连接建立后被 1008 关闭；两种都不许验签。
        if (!rejected) {
            // 连接正常关闭也算拒绝：关键是上面的次数断言。
        }
    }

    private fun Application.moduleUnderTest(): String {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:ws-jwt-single-${UUID.randomUUID()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        UserRepository().createDefaultUsers()

        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRateLimit()
        configureSockets(UserRepository())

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
        return JwtConfig.generateAccessToken("u1", version, sessionId).token
    }
}
