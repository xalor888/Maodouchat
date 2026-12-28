package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChannelPublisherSettingsTable
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureSockets
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.ConversationStateDeletion
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.SignalingRepository
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserSyncRepository
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.service.AccountLifecycleService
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChannelPublisherSettingsRouteTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun Application.moduleUnderTest() {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:channel-publisher-settings-${counter.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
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
                it[id] = "ch_pub"
                it[isGroup] = true
                it[chatType] = ChatType.CHANNEL
                it[groupName] = "Updates"
            }
            ChatParticipants.insert {
                it[joinedAt] = 1_000L
                it[chatId] = "ch_pub"
                it[userId] = "u2"
                it[role] = "OWNER"
            }
            ChatParticipants.insert {
                it[joinedAt] = 1_000L
                it[chatId] = "ch_pub"
                it[userId] = "u3"
                it[role] = "ADMIN"
            }
            ChatParticipants.insert {
                it[joinedAt] = 1_000L
                it[chatId] = "ch_pub"
                it[userId] = "u4"
                it[role] = "MEMBER"
            }
            Chats.insert {
                it[id] = "grp_pub"
                it[isGroup] = true
                it[chatType] = ChatType.GROUP
                it[groupName] = "Group"
            }
            ChatParticipants.insert {
                it[joinedAt] = 1_000L
                it[chatId] = "grp_pub"
                it[userId] = "u2"
                it[role] = "OWNER"
            }
        }
    }

    @Test
    fun `owner and admin settings are isolated per user with monotonic versions and user-scoped sync events`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val ownerToken = client.login("alice@example.com")
        val adminToken = client.login("bob@example.com")
        val subscriberToken = client.login("elena@example.com")
        val syncRepo = UserSyncRepository()

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/channels/ch_pub/publisher-settings").status)
        assertEquals(HttpStatusCode.Unauthorized, client.put("/api/channels/ch_pub/publisher-settings").status)

        val ownerDefault = json.parseToJsonElement(
            client.get("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.bodyAsText(),
        ).jsonObject
        assertEquals("ch_pub", ownerDefault["channelId"]!!.jsonPrimitive.content)
        assertFalse(ownerDefault["signMessages"]!!.jsonPrimitive.boolean)
        assertTrue(ownerDefault["includeCustomTitle"]!!.jsonPrimitive.boolean)
        assertEquals(0L, ownerDefault["version"]!!.jsonPrimitive.long)

        val ownerUpdateResp = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":true,"includeCustomTitle":false,"expectedVersion":0}""")
        }
        assertEquals(HttpStatusCode.OK, ownerUpdateResp.status)
        val ownerV1 = json.parseToJsonElement(ownerUpdateResp.bodyAsText()).jsonObject
        assertTrue(ownerV1["signMessages"]!!.jsonPrimitive.boolean)
        assertFalse(ownerV1["includeCustomTitle"]!!.jsonPrimitive.boolean)
        assertEquals(1L, ownerV1["version"]!!.jsonPrimitive.long)

        val noOpResp = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":true,"includeCustomTitle":false,"expectedVersion":1}""")
        }
        assertEquals(HttpStatusCode.OK, noOpResp.status)
        assertEquals(1L, json.parseToJsonElement(noOpResp.bodyAsText()).jsonObject["version"]!!.jsonPrimitive.long)

        val adminReadAfterOwnerWrite = json.parseToJsonElement(
            client.get("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
            }.bodyAsText(),
        ).jsonObject
        assertFalse(adminReadAfterOwnerWrite["signMessages"]!!.jsonPrimitive.boolean)
        assertEquals(0L, adminReadAfterOwnerWrite["version"]!!.jsonPrimitive.long)

        val adminUpdateResp = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":true,"includeCustomTitle":true,"expectedVersion":0}""")
        }
        assertEquals(HttpStatusCode.OK, adminUpdateResp.status)
        assertEquals(1L, json.parseToJsonElement(adminUpdateResp.bodyAsText()).jsonObject["version"]!!.jsonPrimitive.long)

        val conflictResp = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":false,"includeCustomTitle":true,"expectedVersion":0}""")
        }
        assertEquals(HttpStatusCode.Conflict, conflictResp.status)
        assertEquals(
            "CHANNEL_PUBLISHER_SETTINGS_CONFLICT",
            json.parseToJsonElement(conflictResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
        )

        val resetResp = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":false,"includeCustomTitle":true,"expectedVersion":1}""")
        }
        assertEquals(HttpStatusCode.OK, resetResp.status)
        assertEquals(2L, json.parseToJsonElement(resetResp.bodyAsText()).jsonObject["version"]!!.jsonPrimitive.long)

        val ownerEvents = syncRepo.eventsSince("u2", 1, 0L, 50).events
            .filter { it.kind == UserEventKind.CHANNEL_PUBLISHER_SETTINGS }
        assertEquals(listOf("1", "2"), ownerEvents.map { it.payloadRef })
        assertTrue(ownerEvents.all { it.conversationId == "ch_pub" })

        val adminEvents = syncRepo.eventsSince("u3", 1, 0L, 50).events
            .filter { it.kind == UserEventKind.CHANNEL_PUBLISHER_SETTINGS }
        assertEquals(listOf("1"), adminEvents.map { it.payloadRef })

        val subscriberEvents = syncRepo.eventsSince("u4", 1, 0L, 50).events
            .filter { it.kind == UserEventKind.CHANNEL_PUBLISHER_SETTINGS }
        assertTrue(subscriberEvents.isEmpty())

        val subscriberGet = client.get("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $subscriberToken")
        }
        assertEquals(HttpStatusCode.OK, subscriberGet.status)
        val subscriberPut = client.put("/api/channels/ch_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $subscriberToken")
            contentType(ContentType.Application.Json)
            setBody("""{"signMessages":true,"includeCustomTitle":true,"expectedVersion":0}""")
        }
        assertEquals(HttpStatusCode.Forbidden, subscriberPut.status)
        assertEquals(
            "CHANNEL_PUBLISHER_ROLE_REQUIRED",
            json.parseToJsonElement(subscriberPut.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `membership and chat type checks prevent unauthorized access and cleanup removes rows`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val ownerToken = client.login("alice@example.com")
        val outsiderToken = client.login("elena@example.com")

        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/channels/ch_missing/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.status,
        )
        val outsiderGet = client.get("/api/channels/grp_pub/publisher-settings") {
            header(HttpHeaders.Authorization, "Bearer $outsiderToken")
        }
        assertEquals(HttpStatusCode.Forbidden, outsiderGet.status)
        assertEquals(
            "CHANNEL_NOT_MEMBER",
            json.parseToJsonElement(outsiderGet.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.get("/api/channels/grp_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.put("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"signMessages":true,"includeCustomTitle":true,"expectedVersion":-1}""")
            }.status,
        )

        val adminToken = client.login("bob@example.com")
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"signMessages":true,"includeCustomTitle":true,"expectedVersion":0}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"signMessages":true,"includeCustomTitle":false,"expectedVersion":0}""")
            }.status,
        )

        transaction {
            ConversationStateDeletion.deleteParticipantState("ch_pub", "u3")
            assertEquals(1L, ChannelPublisherSettingsTable.selectAll().count())
        }
        assertNotNull(AccountLifecycleService().deleteAccount("u2", "password123"))
        transaction {
            assertEquals(0L, ChannelPublisherSettingsTable.selectAll().count())
        }
    }

    @Test
    fun `deleteConversation removes all channel publisher settings rows for that channel`() = testApplication {
        application {
            moduleUnderTest()
            seedFixtures()
        }
        val ownerToken = client.login("alice@example.com")
        val adminToken = client.login("bob@example.com")

        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $ownerToken")
                contentType(ContentType.Application.Json)
                setBody("""{"signMessages":true,"includeCustomTitle":true,"expectedVersion":0}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/channels/ch_pub/publisher-settings") {
                header(HttpHeaders.Authorization, "Bearer $adminToken")
                contentType(ContentType.Application.Json)
                setBody("""{"signMessages":true,"includeCustomTitle":false,"expectedVersion":0}""")
            }.status,
        )
        transaction {
            assertEquals(2L, ChannelPublisherSettingsTable.selectAll().count())
            ConversationStateDeletion.deleteConversation("ch_pub")
            assertEquals(0L, ChannelPublisherSettingsTable.selectAll().count())
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
