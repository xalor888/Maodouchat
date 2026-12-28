package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelMessageViews
import com.maodouchat.server.db.ChannelPostComments
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.MessagingV2Messages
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
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelStatisticsRouteTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-statistics-route-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("SEED_DEMO_USERS", "true")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        val signalingRepo = SignalingRepository()
        val callInviteRateLimiter = CallInviteRateLimiter()
        configureSockets(userRepo, signalingRepo = signalingRepo, callInviteRateLimiter = callInviteRateLimiter)
        configureRouting(
            userRepo,
            PostRepository(),
            FakeAiGateway(),
            signalingRepo = signalingRepo,
            callInviteRateLimiter = callInviteRateLimiter,
        )
    }

    private suspend fun io.ktor.client.HttpClient.login(email: String): String =
        (json.parseToJsonElement(
            post("/api/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("""{"email":"$email","password":"password123"}""")
            }.bodyAsText(),
        ) as JsonObject)["token"]!!.jsonPrimitive.content

    private fun seedFixtures() {
        transaction {
            Chats.insert {
                it[id] = "ch_stats"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Stats"
            }
            listOf("u2" to "OWNER", "u3" to "ADMIN").forEach { (userId, role) ->
                ChatParticipants.insert {
                    it[chatId] = "ch_stats"
                    it[ChatParticipants.userId] = userId
                    it[joinedAt] = 1L
                    it[ChatParticipants.role] = role
                }
            }
            Chats.insert {
                it[id] = "grp_stats"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Group"
            }
            ChatParticipants.insert {
                it[chatId] = "grp_stats"
                it[userId] = "u2"
                it[joinedAt] = 1L
                it[role] = "OWNER"
            }
            listOf("m1", "m2").forEachIndexed { index, id ->
                MessagingV2Messages.insert {
                    it[MessagingV2Messages.id] = id
                    it[conversationId] = "ch_stats"
                    it[senderUserId] = "u2"
                    it[senderDeviceId] = 1
                    it[kind] = "DATA"
                    it[recordClass] = "MESSAGE"
                    it[clientTimestamp] = 1000L - index
                    it[serverTimestamp] = 1000L - index
                    it[requestDigest] = id.padEnd(64, '0').take(64)
                }
            }
            ChannelMessageViews.insert {
                it[chatId] = "ch_stats"
                it[messageId] = "m1"
                it[viewerId] = "u3"
                it[viewedAt] = 1000L
            }
            ChannelPostComments.insert {
                it[id] = "c1"
                it[channelId] = "ch_stats"
                it[postId] = "m1"
                it[authorId] = "u3"
                it[content] = "comment"
                it[createdAt] = 1000L
                it[deletedAt] = null
                it[editedAt] = null
            }
        }
    }

    @Test
    fun `channel statistics endpoint returns aggregates and enforces membership`() = testApplication {
        application { moduleUnderTest() }
        val ownerToken = client.login("alice@example.com")
        val outsiderToken = client.login("elena@example.com")
        seedFixtures()

        assertEquals(
            HttpStatusCode.Unauthorized,
            client.get("/api/channels/ch_stats/statistics").status,
        )
        val response = client.get("/api/channels/ch_stats/statistics") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals("ch_stats", body["channelId"]!!.jsonPrimitive.content)
        assertEquals(2, body["totalPosts"]!!.jsonPrimitive.int)
        assertEquals(1L, body["totalViews"]!!.jsonPrimitive.long)
        assertEquals(1, body["totalComments"]!!.jsonPrimitive.int)
        assertEquals(2, body["subscriberCount"]!!.jsonPrimitive.int)
        assertEquals(1L, body["viewCountsByMessageId"]!!.jsonObject["m1"]!!.jsonPrimitive.long)
        assertEquals(1, body["commentCountsByMessageId"]!!.jsonObject["m1"]!!.jsonPrimitive.int)

        assertEquals(
            HttpStatusCode.Forbidden,
            client.get("/api/channels/ch_stats/statistics") {
                header(HttpHeaders.Authorization, "Bearer $outsiderToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("/api/channels/grp_stats/statistics") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.status,
        )
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
