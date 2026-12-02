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
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * W32 群成员管理审计：路由级回归。
 *
 * 这些用例直接打 HTTP，覆盖 API 契约与可本地化错误码，避免只测仓储层时
 * 漏掉路由自己拼的响应。
 */
class GroupRenameContractRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:group-member-audit-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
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
            FakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
        configurePollRouting()
        configureDeveloperRouting()
        configureAdminEnhanceRouting(
            announcementRepo = AnnouncementRepository(),
            userTagRepo = UserTagRepository(),
            rateLimitStatsRepo = RateLimitStatsRepository(),
        )
        configureSecretSurfaceRouting(userRepo = userRepo)
    }

    private fun extractToken(body: String): String =
        json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content

    private suspend fun HttpClient.login(email: String): String {
        val response = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return extractToken(response.bodyAsText())
    }

    private suspend fun HttpClient.acceptAllGroupInvites(token: String) {
        val response = get("/api/group-invitations") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        json.parseToJsonElement(response.bodyAsText()).jsonArray.forEach { element ->
            val id = element.jsonObject["id"]!!.jsonPrimitive.content
            val accepted = post("/api/group-invitations/$id/accept") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, accepted.status, accepted.bodyAsText())
        }
    }

    private suspend fun HttpClient.createGroup(token: String, name: String): String {
        val response = post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["u2"],"isGroup":true,"groupName":"$name"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return json.parseToJsonElement(response.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.rename(token: String, chatId: String, body: String): HttpResponse =
        put("/api/chats/$chatId/name") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    @Test
    fun `rename accepts groupName only body and keeps legacy payload compatible`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val chatId = client.createGroup(owner, "Rename Contract")
        client.acceptAllGroupInvites(member)

        val plain = client.rename(owner, chatId, """{"groupName":"Plain Payload"}""")
        assertEquals(HttpStatusCode.OK, plain.status, plain.bodyAsText())
        assertEquals(
            "Plain Payload",
            json.parseToJsonElement(plain.bodyAsText()).jsonObject["groupName"]!!.jsonPrimitive.content,
        )

        val legacy = client.rename(
            owner,
            chatId,
            """{"participantIds":[],"isGroup":true,"groupName":"Legacy Payload"}""",
        )
        assertEquals(HttpStatusCode.OK, legacy.status, legacy.bodyAsText())
        assertEquals(
            "Legacy Payload",
            json.parseToJsonElement(legacy.bodyAsText()).jsonObject["groupName"]!!.jsonPrimitive.content,
        )

        val blank = client.rename(owner, chatId, """{"groupName":"   "}""")
        assertEquals(HttpStatusCode.BadRequest, blank.status, blank.bodyAsText())
        assertEquals("GROUP_NAME_INVALID", json.parseToJsonElement(blank.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)

        val tooLong = client.rename(owner, chatId, """{"groupName":"${"x".repeat(51)}"}""")
        assertEquals(HttpStatusCode.BadRequest, tooLong.status, tooLong.bodyAsText())
        assertEquals("GROUP_NAME_INVALID", json.parseToJsonElement(tooLong.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)
    }

}
