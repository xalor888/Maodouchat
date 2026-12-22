package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.deleteMessagingV2ConversationInTx
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChannelViewCountRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-view-count-route-${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
            ChannelViewTestAiGateway,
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

    private fun seedFixtures() {
        transaction {
            // 频道 ch_1：alice(u2) 与 bob(u3) 为成员；elena(u4) 非成员。
            Chats.insert {
                it[id] = "ch_1"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "News"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[chatId] = "ch_1"
                it[userId] = "u2"
                it[role] = "OWNER"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[chatId] = "ch_1"
                it[userId] = "u3"
                it[role] = "MEMBER"
            }
            MessagingV2Messages.insert {
                it[id] = "msg_ch1_1"
                it[conversationId] = "ch_1"
                it[senderUserId] = "u2"
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[recordClass] = "MESSAGE"
                it[clientTimestamp] = 1000L
                it[serverTimestamp] = 1000L
                it[requestDigest] = "a".repeat(64)
            }

            // 普通群 grp_1：验证非频道返回 404。
            Chats.insert {
                it[id] = "grp_1"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Friends"
            }
            ChatParticipants.insert {
                it[joinedAt] = System.currentTimeMillis()
                it[chatId] = "grp_1"
                it[userId] = "u2"
                it[role] = "OWNER"
            }
            MessagingV2Messages.insert {
                it[id] = "msg_grp1_1"
                it[conversationId] = "grp_1"
                it[senderUserId] = "u2"
                it[senderDeviceId] = 1
                it[kind] = "TEXT"
                it[recordClass] = "MESSAGE"
                it[clientTimestamp] = 1000L
                it[serverTimestamp] = 1000L
                it[requestDigest] = "b".repeat(64)
            }
        }
    }

    @Test
    fun `channel view endpoints enforce auth, membership, chat type, ownership, and deduplication`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        // 未登录 → 401
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/channels/ch_1/messages/msg_ch1_1/views").status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.get("/api/channels/ch_1/messages/msg_ch1_1/views").status,
        )

        val aliceToken = client.login("alice@example.com") // u2 (member)
        val bobToken = client.login("bob@example.com")     // u3 (member)
        val elenaToken = client.login("elena@example.com") // u4 (non-member)

        // 不存在的频道 → 404
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/channels/ch_missing/messages/msg_ch1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/channels/ch_missing/messages/msg_ch1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )

        // 非频道会话（GROUP）→ 404
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/channels/grp_1/messages/msg_grp1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/channels/grp_1/messages/msg_grp1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )

        // 非成员访问（无论消息存在还是不存在）均返回 403，避免枚举私有频道消息存在性
        for (targetMessageId in listOf("msg_ch1_1", "msg_does_not_exist")) {
            assertEquals(
                HttpStatusCode.Forbidden,
                client.post("/api/channels/ch_1/messages/$targetMessageId/views") {
                    header(HttpHeaders.Authorization, "Bearer $elenaToken")
                }.status,
            )
            assertEquals(
                HttpStatusCode.Forbidden,
                client.get("/api/channels/ch_1/messages/$targetMessageId/views") {
                    header(HttpHeaders.Authorization, "Bearer $elenaToken")
                }.status,
            )
        }

        // 成员访问不存在的消息 / 属于其他会话的消息 → 404
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/channels/ch_1/messages/msg_grp1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/channels/ch_1/messages/msg_grp1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/channels/ch_1/messages/msg_missing/views") {
                header(HttpHeaders.Authorization, "Bearer $aliceToken")
            }.status,
        )

        // 初始阅读数为 0
        val initialGet = client.get("/api/channels/ch_1/messages/msg_ch1_1/views") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, initialGet.status, initialGet.bodyAsText())
        val initialJson = json.parseToJsonElement(initialGet.bodyAsText()).jsonObject
        assertTrue(initialJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals(0L, initialJson["count"]!!.jsonPrimitive.long)

        // 成员 1 首次 POST → count=1
        val firstPost = client.post("/api/channels/ch_1/messages/msg_ch1_1/views") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, firstPost.status, firstPost.bodyAsText())
        val firstJson = json.parseToJsonElement(firstPost.bodyAsText()).jsonObject
        assertTrue(firstJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1L, firstJson["count"]!!.jsonPrimitive.long)

        // 成员 1 重复 POST → 幂等仍为 count=1
        val repeatPost = client.post("/api/channels/ch_1/messages/msg_ch1_1/views") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, repeatPost.status, repeatPost.bodyAsText())
        assertEquals(1L, json.parseToJsonElement(repeatPost.bodyAsText()).jsonObject["count"]!!.jsonPrimitive.long)

        // 成员 2 POST → count=2
        val secondMemberPost = client.post("/api/channels/ch_1/messages/msg_ch1_1/views") {
            header(HttpHeaders.Authorization, "Bearer $bobToken")
        }
        assertEquals(HttpStatusCode.OK, secondMemberPost.status, secondMemberPost.bodyAsText())
        assertEquals(2L, json.parseToJsonElement(secondMemberPost.bodyAsText()).jsonObject["count"]!!.jsonPrimitive.long)

        // 两个成员 GET 均返回 count=2
        for (token in listOf(aliceToken, bobToken)) {
            val getResp = client.get("/api/channels/ch_1/messages/msg_ch1_1/views") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            assertEquals(HttpStatusCode.OK, getResp.status, getResp.bodyAsText())
            val getJson = json.parseToJsonElement(getResp.bodyAsText()).jsonObject
            assertTrue(getJson["ok"]!!.jsonPrimitive.boolean)
            assertEquals(2L, getJson["count"]!!.jsonPrimitive.long)
        }
    }

    @Test
    fun `deleting a conversation removes its channel message view records`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }

        val aliceToken = client.login("alice@example.com")
        val postResp = client.post("/api/channels/ch_1/messages/msg_ch1_1/views") {
            header(HttpHeaders.Authorization, "Bearer $aliceToken")
        }
        assertEquals(HttpStatusCode.OK, postResp.status)
        transaction {
            assertEquals(1L, ChannelMessageViews.selectAll().count())
            deleteMessagingV2ConversationInTx("ch_1")
            assertEquals(0L, ChannelMessageViews.selectAll().count())
        }
    }

    private companion object {
        val counter = AtomicInteger()
    }
}

private object ChannelViewTestAiGateway : AiGateway {
    override val model: String = "test-model"
}
