package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.CallInviteRateLimiter
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PresenceExceptionsRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:presence-exceptions-route-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
            PresenceTestAiGateway,
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private fun extractToken(body: String): String =
        (json.parseToJsonElement(body) as JsonObject)["token"]!!.jsonPrimitive.content

    private suspend fun io.ktor.client.HttpClient.login(email: String): String = extractToken(
        post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }.bodyAsText(),
    )

    @Test
    fun `GET and PUT presence-exceptions enforce auth, conflict resolution, and size limit`() = testApplication {
        application { moduleUnderTest() }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/privacy/presence-exceptions").status)

        val aliceToken = client.login("alice@example.com")

        val emptyResp = client.get("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, emptyResp.status, emptyResp.bodyAsText())
        val emptyJson = json.parseToJsonElement(emptyResp.bodyAsText()).jsonObject
        assertTrue(emptyJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals(emptyList(), emptyJson["allow"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(emptyList(), emptyJson["deny"]!!.jsonArray.map { it.jsonPrimitive.content })

        val putResp = client.put("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            // alice=u2 (self), bob=u3, elena=u4
            setBody("""{"allow":["u3","u4","u2","missing"],"deny":["u4","u4","u2"]}""")
        }
        assertEquals(HttpStatusCode.OK, putResp.status, putResp.bodyAsText())
        val putJson = json.parseToJsonElement(putResp.bodyAsText()).jsonObject
        assertEquals(listOf("u3"), putJson["allow"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("u4"), putJson["deny"]!!.jsonArray.map { it.jsonPrimitive.content })

        val getResp = client.get("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, getResp.status, getResp.bodyAsText())
        val getJson = json.parseToJsonElement(getResp.bodyAsText()).jsonObject
        assertEquals(listOf("u3"), getJson["allow"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("u4"), getJson["deny"]!!.jsonArray.map { it.jsonPrimitive.content })

        val oversized = (1..201).joinToString(",") { "\"x$it\"" }
        val tooManyResp = client.put("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"allow":[$oversized],"deny":[]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooManyResp.status, tooManyResp.bodyAsText())
    }

    @Test
    fun `GET user profile reflects DENY and ALLOW exceptions for isOnline and lastSeen`() = testApplication {
        application { moduleUnderTest() }
        val aliceToken = client.login("alice@example.com") // u2
        val bobToken = client.login("bob@example.com")     // u3

        // 先建立 1:1 会话，确保 lastSeen 判定会进入 target 在线隐私/例外分支。
        val created = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["u3"],"chatType":"DIRECT"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())

        // 标记 bob (u3) 在线且有有效 lastSeen
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.isOnline] = true
                it[Users.lastSeen] = 1_700_000_000_000L
                it[Users.showOnline] = true
                it[Users.onlineVisibility] = "everyone"
            }
        }

        // bob (u3) 将 alice (u2) 加入 DENY
        val denyResp = client.put("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"allow":[],"deny":["u2"]}""")
        }
        assertEquals(HttpStatusCode.OK, denyResp.status, denyResp.bodyAsText())

        val deniedProfile = json.parseToJsonElement(
            client.get("/api/users/u3") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.bodyAsText(),
        ).jsonObject
        assertFalse(deniedProfile["isOnline"]?.jsonPrimitive?.boolean ?: false, "DENY 应隐藏 isOnline")
        assertEquals(0L, deniedProfile["lastSeen"]?.jsonPrimitive?.longOrNull ?: 0L, "DENY 应隐藏 lastSeen")
        assertNull(deniedProfile["lastSeenBucket"]?.jsonPrimitive?.contentOrNull, "DENY 应隐藏 lastSeenBucket")

        // bob (u3) 改为 contacts + ALLOW alice (u2)
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.showOnline] = true
                it[Users.onlineVisibility] = "contacts"
            }
        }
        val allowResp = client.put("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"allow":["u2"],"deny":[]}""")
        }
        assertEquals(HttpStatusCode.OK, allowResp.status, allowResp.bodyAsText())

        val allowedProfile = json.parseToJsonElement(
            client.get("/api/users/u3") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.bodyAsText(),
        ).jsonObject
        assertTrue(allowedProfile["isOnline"]?.jsonPrimitive?.boolean ?: false, "ALLOW 应覆盖 contacts 暴露 isOnline")
        assertEquals(1_700_000_000_000L, allowedProfile["lastSeen"]?.jsonPrimitive?.longOrNull, "ALLOW 应暴露 lastSeen")
        assertNotNull(allowedProfile["lastSeenBucket"]?.jsonPrimitive?.contentOrNull, "ALLOW 应暴露 lastSeenBucket")

        // bob (u3) 关闭 showOnline=false → ALLOW 也必须隐藏
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.showOnline] = false
            }
        }
        val hiddenProfile = json.parseToJsonElement(
            client.get("/api/users/u3") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.bodyAsText(),
        ).jsonObject
        assertFalse(hiddenProfile["isOnline"]?.jsonPrimitive?.boolean ?: false, "showOnline=false 应仍隐藏 isOnline")
        assertEquals(0L, hiddenProfile["lastSeen"]?.jsonPrimitive?.longOrNull ?: 0L, "showOnline=false 应仍隐藏 lastSeen")
        assertNull(hiddenProfile["lastSeenBucket"]?.jsonPrimitive?.contentOrNull, "showOnline=false 应仍隐藏 lastSeenBucket")
    }

    @Test
    fun `PUT users privacy nobody keeps showOnline master so ALLOW exception still works`() = testApplication {
        application { moduleUnderTest() }
        val aliceToken = client.login("alice@example.com") // u2 viewer
        val bobToken = client.login("bob@example.com")     // u3 target

        val created = client.post("/api/chats") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
            contentType(ContentType.Application.Json)
            setBody("""{"participantIds":["u3"],"chatType":"DIRECT"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        transaction {
            Users.update({ Users.id eq "u3" }) {
                it[Users.isOnline] = true
                it[Users.lastSeen] = 1_700_000_000_000L
                it[Users.showOnline] = true
                it[Users.onlineVisibility] = "everyone"
            }
        }
        // bob: ALLOW alice
        val allowResp = client.put("/api/privacy/presence-exceptions") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"allow":["u2"],"deny":[]}""")
        }
        assertEquals(HttpStatusCode.OK, allowResp.status, allowResp.bodyAsText())

        // bob 通过正式隐私接口把范围设为 nobody（不传 showOnline）：全局总闸不应被强制关掉
        val privacyResp = client.put("/api/users/privacy") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"onlineVisibility":"nobody"}""")
        }
        assertEquals(HttpStatusCode.OK, privacyResp.status, privacyResp.bodyAsText())
        val privacyJson = json.parseToJsonElement(privacyResp.bodyAsText()).jsonObject
        assertEquals("nobody", privacyJson["onlineVisibility"]?.jsonPrimitive?.contentOrNull)
        assertTrue(
            // encodeDefaults=false：showOnline 默认 true 时响应会省略该字段；缺省即 true。
            privacyJson["showOnline"]?.jsonPrimitive?.boolean ?: true,
            "设 nobody 不应强制把 showOnline 写成 false，实际响应=$privacyJson",
        )

        val allowedProfile = json.parseToJsonElement(
            client.get("/api/users/u3") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.bodyAsText(),
        ).jsonObject
        assertTrue(allowedProfile["isOnline"]?.jsonPrimitive?.boolean ?: false, "nobody + ALLOW 应仍暴露 isOnline")
        assertEquals(1_700_000_000_000L, allowedProfile["lastSeen"]?.jsonPrimitive?.longOrNull)
        assertNotNull(allowedProfile["lastSeenBucket"]?.jsonPrimitive?.contentOrNull)

        // 显式关闭全局总闸后 ALLOW 不再生效
        val offResp = client.put("/api/users/privacy") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
            contentType(ContentType.Application.Json)
            setBody("""{"showOnline":false}""")
        }
        assertEquals(HttpStatusCode.OK, offResp.status, offResp.bodyAsText())
        val hiddenProfile = json.parseToJsonElement(
            client.get("/api/users/u3") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.bodyAsText(),
        ).jsonObject
        assertFalse(hiddenProfile["isOnline"]?.jsonPrimitive?.boolean ?: false, "showOnline=false 总闸关闭后 ALLOW 不生效")
        assertEquals(0L, hiddenProfile["lastSeen"]?.jsonPrimitive?.longOrNull ?: 0L)
        assertNull(hiddenProfile["lastSeenBucket"]?.jsonPrimitive?.contentOrNull)
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object PresenceTestAiGateway : AiGateway {
    override val model: String = "test-model"
}
