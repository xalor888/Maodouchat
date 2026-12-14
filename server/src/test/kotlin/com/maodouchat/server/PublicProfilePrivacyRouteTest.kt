package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAdminEnhanceRouting
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureDeveloperRouting
import com.maodouchat.server.plugins.configurePollRouting
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSecretSurfaceRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AnnouncementRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.RateLimitStatsRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserTagRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 资料响应的隐私边界（安全向回归）：公开面不得带出 email；精确 lastSeen 只对
 * 「存在 1:1 会话」的 viewer 可见；本人 /me 才返回完整私有资料。
 *
 * 这条守卫防的是「把某个路由的映射从 toPublicUser 换成 toPrivateUser / getById」
 * 这类静默越权——状态码仍是 200，只有字段差异，普通 CRUD 测试看不出来。
 */
class PublicProfilePrivacyRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:profile-privacy-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        val postRepo = PostRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            postRepo,
            AiGatewayStub,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter
        )
        configurePollRouting()
        configureDeveloperRouting()
        configureAdminEnhanceRouting(
            announcementRepo = AnnouncementRepository(),
            userTagRepo = UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository()
        )
        configureSecretSurfaceRouting(userRepo = userRepo)
    }

    private fun extractToken(body: String): String =
        (json.parseToJsonElement(body) as JsonObject)["token"]!!.jsonPrimitive.content

    @Test
    fun `public profile hides email and lastSeen unless direct chat peer`() = testApplication {
        application { moduleUnderTest() }
        val aliceToken = extractToken(
            client.post("/api/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"alice@example.com","password":"password123"}""")
            }.bodyAsText()
        )

        val stranger = client.get("/api/users/u9") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, stranger.status, stranger.bodyAsText())
        val strangerBody = json.parseToJsonElement(stranger.bodyAsText()).jsonObject
        assertEquals("", strangerBody["email"]?.jsonPrimitive?.content.orEmpty(), "公开资料不得带邮箱")
        assertFalse("lastSeen" in strangerBody && strangerBody["lastSeen"]!!.jsonPrimitive.content != "0",
            "无 1:1 会话时不得返回精确 lastSeen：${stranger.bodyAsText()}")

        // 目录同样是公开面：任何人都不能从列表里批量拿到邮箱。
        val directory = client.get("/api/users") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, directory.status, directory.bodyAsText())
        val entries = json.parseToJsonElement(directory.bodyAsText()) as JsonArray
        assertTrue(entries.isNotEmpty(), directory.bodyAsText())
        entries.forEach { entry ->
            val email = entry.jsonObject["email"]?.jsonPrimitive?.content
            assertTrue(email.isNullOrEmpty(), "用户目录泄露邮箱：$entry")
        }

        // 建立 1:1 会话后，对方 lastSeen 才可见；邮箱仍然隐藏。
        val created = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["u9"],"chatType":"DIRECT"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())

        val peer = client.get("/api/users/u9") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, peer.status, peer.bodyAsText())
        val peerBody = json.parseToJsonElement(peer.bodyAsText()).jsonObject
        assertEquals("", peerBody["email"]?.jsonPrimitive?.content.orEmpty(), "有 1:1 会话也不得带邮箱")
        assertNotNull(peerBody["lastSeen"], "1:1 会话对端应看到 lastSeen：${peer.bodyAsText()}")

        // 本人视图才带私有字段。
        val me = client.get("/api/users/me") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, me.status, me.bodyAsText())
        assertEquals(
            "alice@example.com",
            json.parseToJsonElement(me.bodyAsText()).jsonObject["email"]!!.jsonPrimitive.content,
        )

        // /me/public 是给他人看的那份：无邮箱。
        val mePublic = client.get("/api/users/me/public") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, mePublic.status, mePublic.bodyAsText())
        val mePublicUser = json.parseToJsonElement(mePublic.bodyAsText()).jsonObject["user"]!!.jsonObject
        assertEquals("", mePublicUser["email"]?.jsonPrimitive?.content.orEmpty(), "/me/public 不得带邮箱")
    }
}

private object AiGatewayStub : AiGateway {
    override val model: String = "test-model"
}
