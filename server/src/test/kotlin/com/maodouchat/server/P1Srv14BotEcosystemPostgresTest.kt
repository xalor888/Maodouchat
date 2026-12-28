package com.maodouchat.server

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.PinnedMessages
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.MAX_MUTE_DURATION_MS
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureRouting
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.createDefaultUsers
import com.maodouchat.server.repository.insert as insertServiceMessage
import com.maodouchat.server.service.AiGateway
import com.maodouchat.server.service.RuntimeConfigService
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import kotlinx.coroutines.runBlocking
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import java.sql.DriverManager
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Tag("postgres")
class P1Srv14BotEcosystemPostgresTest {
    private val json = Json { ignoreUnknownKeys = true }

    private var database: Database? = null
    private var baseUrl: String = ""
    private var schema: String = ""
    private var scopedUrl: String = ""
    private var applicationName: String = ""

    private fun postgresBaseUrl(): String {
        val url = System.getenv("POSTGRES_TEST_DATABASE_URL")
            ?.takeIf(String::isNotBlank)
            ?: error("POSTGRES_TEST_DATABASE_URL is required for postgresIntegrationTest")
        require(url.startsWith("jdbc:postgresql://")) { "PostgreSQL integration URL required" }
        return url
    }

    private fun withScopedDatabase(block: () -> Unit) {
        baseUrl = postgresBaseUrl()
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        schema = "maodou_p1srv14_$suffix"
        applicationName = "p1srv14_$suffix"
        scopedUrl = baseUrl + (if ('?' in baseUrl) "&" else "?") +
            "currentSchema=$schema&ApplicationName=$applicationName"
        DriverManager.getConnection(baseUrl).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA \"$schema\"") }
        }
        try {
            block()
        } finally {
            database = null
            DriverManager.getConnection(baseUrl).use { connection ->
                connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE") }
            }
        }
    }

    private fun setDatabaseProperties() {
        System.setProperty("DATABASE_URL", scopedUrl)
        System.setProperty("DATABASE_DRIVER", "org.postgresql.Driver")
        System.setProperty("JWT_SECRET", "test-secret-12345678901234567890")
        System.setProperty("AUTH_RATE_LIMIT_PER_MINUTE", "1000")
        System.setProperty("MASTER_ADMINS", "u1")
        System.setProperty("SEED_DEMO_USERS", "true")
    }

    private fun Application.moduleUnderTest() {
        database = Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        RuntimeConfigService.invalidate()
        val userRepo = UserRepository()
        userRepo.createDefaultUsers()
        configureAuthentication()
        configureSerialization()
        configureStatusPages()
        configureRouting(userRepo, PostRepository(), TestAiGateway())
    }

    private class TestAiGateway : AiGateway {
        override val model: String = "p1-srv-14-test"
    }

    private fun createBot(ownerId: String, suffix: String): Pair<String, String> {
        val created = runBlocking {
            BotRepository.create(
                ownerUserId = ownerId,
                name = "P1 SRV 14 $suffix",
                username = "p1srv14_$suffix",
                description = null,
            )
        }
        val success = created as BotCreateResult.Success
        return success.bot.id to requireNotNull(success.bot.tokenOnce)
    }

    private suspend fun createGroup(botId: String, humanIds: List<String>): String =
        ConversationCreationRepository().create(
            participantIds = (humanIds + botId).distinct(),
            isGroup = true,
            groupName = "P1-SRV-14 group",
            creatorId = botId,
        ).id

    private suspend fun seedServiceMessage(
        chatId: String,
        botId: String,
        content: String,
        type: String = "TEXT",
    ): String {
        val messageId = "p1srv14_m_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        assertTrue(
            ServiceMessageRepository().insertServiceMessage(
                id = messageId,
                chatId = chatId,
                botUserId = botId,
                content = content,
                timestamp = System.currentTimeMillis(),
                type = type,
            ),
            "failed to seed service message $messageId",
        )
        return messageId
    }

    private fun seedPinnedMessage(chatId: String, botId: String, messageId: String) {
        transaction {
            insertMessagingV2MessageFixture(
                messageId = messageId,
                conversationId = chatId,
                senderUserId = botId,
                timestamp = System.currentTimeMillis(),
            )
            PinnedMessages.insert {
                it[PinnedMessages.chatId] = chatId
                it[PinnedMessages.messageId] = messageId
                it[PinnedMessages.pinnedBy] = botId
                it[PinnedMessages.pinnedAt] = System.currentTimeMillis()
            }
        }
    }

    private fun setRuntimeFlag(key: String, value: String) {
        assertTrue(RuntimeConfigService.set(key, value, "u1"), "failed to set $key=$value")
    }

    private suspend fun HttpClient.login(email: String): String {
        val response = post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("""{"email":"$email","password":"password123"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return bodyJson(response.bodyAsText())["token"]!!.jsonPrimitive.content
    }

    private suspend fun HttpClient.botPost(
        path: String,
        botToken: String,
        body: String,
    ): HttpResponse = post(path) {
        header("X-Bot-Token", botToken)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpClient.userPost(
        path: String,
        userToken: String,
        body: String,
    ): HttpResponse = post(path) {
        header(HttpHeaders.Authorization, "Bearer $userToken")
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun bodyJson(text: String): JsonObject = json.parseToJsonElement(text).jsonObject

    private suspend fun activeLockWaiters(): Int = withContext(Dispatchers.IO) {
        DriverManager.getConnection(scopedUrl).use { connection ->
            connection.prepareStatement(
                """
                SELECT count(*)
                FROM pg_stat_activity
                WHERE application_name = ?
                  AND state = 'active'
                  AND wait_event_type = 'Lock'
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, applicationName)
                statement.executeQuery().use { result ->
                    assertTrue(result.next())
                    result.getInt(1)
                }
            }
        }
    }

    private suspend fun awaitPinnedMessageLockWaiters(expected: Int) {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < deadline) {
            if (activeLockWaiters() >= expected) return
            delay(25)
        }
        error("timed out waiting for $expected active database lock waiters")
    }

    @Test
    fun `concurrent unpin never re-pins and repeated unpin stays idempotent`() = withScopedDatabase {
        setDatabaseProperties()
        testApplication {
            application { moduleUnderTest() }
            client.get("/health/live")
            val (botId, botToken) = createBot("u1", "unpin_${System.nanoTime()}")
            val chatId = createGroup(botId, listOf("u1"))
            val messageId = "p1srv14_pin_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            seedPinnedMessage(chatId, botId, messageId)
            val body = """{"chatId":"$chatId","messageId":"$messageId"}"""

            val lockConnection = DriverManager.getConnection(scopedUrl)
            lockConnection.autoCommit = false
            lockConnection.prepareStatement(
                "SELECT chat_id FROM pinned_messages WHERE chat_id = ? AND message_id = ? FOR UPDATE",
            ).use { statement ->
                statement.setString(1, chatId)
                statement.setString(2, messageId)
                statement.executeQuery().use { result ->
                    assertTrue(result.next(), "seed pin must exist before taking its row lock")
                }
            }

            val responses = coroutineScope {
                val concurrent = listOf(
                    async { client.botPost("/api/bot/unpinChatMessage", botToken, body) },
                    async { client.botPost("/api/bot/unpinChatMessage", botToken, body) },
                )
                try {
                    awaitPinnedMessageLockWaiters(2)
                } finally {
                    lockConnection.commit()
                    lockConnection.close()
                }
                concurrent.awaitAll()
            }
            responses.forEach { response ->
                assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
                assertFalse(
                    bodyJson(response.bodyAsText())["pinned"]!!.jsonPrimitive.boolean,
                    "unpin response must report the actual unpinned state: ${response.bodyAsText()}",
                )
            }

            val remainingPins = transaction {
                PinnedMessages.selectAll()
                    .where { PinnedMessages.chatId eq chatId }
                    .count()
            }
            assertEquals(0L, remainingPins, "concurrent unpin must never toggle the message back to pinned")

            val repeated = client.botPost("/api/bot/unpinChatMessage", botToken, body)
            assertEquals(HttpStatusCode.OK, repeated.status, repeated.bodyAsText())
            val repeatedJson = bodyJson(repeated.bodyAsText())
            assertFalse(repeatedJson["pinned"]!!.jsonPrimitive.boolean)
            assertTrue(repeatedJson["alreadyUnpinned"]?.jsonPrimitive?.boolean == true)
        }
    }

    @Test
    fun `setChatPermissions clamps mute deadline to thirty days and keeps short deadlines`() = withScopedDatabase {
        setDatabaseProperties()
        testApplication {
            application { moduleUnderTest() }
            client.get("/health/live")
            val (botId, botToken) = createBot("u1", "perms_${System.nanoTime()}")
            val chatId = createGroup(botId, listOf("u1"))

            val shortDeadline = System.currentTimeMillis() + 3_600_000L
            val shortResponse = client.botPost(
                "/api/bot/setChatPermissions",
                botToken,
                """{"chatId":"$chatId","canSendMessages":false,"until":$shortDeadline}""",
            )
            assertEquals(HttpStatusCode.OK, shortResponse.status, shortResponse.bodyAsText())
            assertEquals(shortDeadline, bodyJson(shortResponse.bodyAsText())["muteUntil"]!!.jsonPrimitive.long)

            val before = System.currentTimeMillis()
            val longResponse = client.botPost(
                "/api/bot/setChatPermissions",
                botToken,
                """{"chatId":"$chatId","canSendMessages":false,"until":${Long.MAX_VALUE}}""",
            )
            val after = System.currentTimeMillis()
            assertEquals(HttpStatusCode.OK, longResponse.status, longResponse.bodyAsText())
            val clamped = bodyJson(longResponse.bodyAsText())["muteUntil"]!!.jsonPrimitive.long
            assertTrue(
                clamped in (before + MAX_MUTE_DURATION_MS)..(after + MAX_MUTE_DURATION_MS),
                "muteUntil=$clamped must be clamped to now+30d, not accepted as Long.MAX_VALUE",
            )
            val persisted = transaction {
                ChatParticipants.selectAll()
                    .where { (ChatParticipants.chatId eq chatId) and (ChatParticipants.userId eq "u1") }
                    .single()[ChatParticipants.mutedUntil]
            }
            assertEquals(clamped, persisted)

            val unmute = client.botPost(
                "/api/bot/setChatPermissions",
                botToken,
                """{"chatId":"$chatId","canSendMessages":true,"until":${Long.MAX_VALUE}}""",
            )
            assertEquals(HttpStatusCode.OK, unmute.status, unmute.bodyAsText())
            assertEquals(0L, bodyJson(unmute.bodyAsText())["muteUntil"]!!.jsonPrimitive.long)
        }
    }

    @Test
    fun `bot callback is limited to sixty requests per user per minute`() = withScopedDatabase {
        setDatabaseProperties()
        testApplication {
            application { moduleUnderTest() }
            client.get("/health/live")
            val (botId, _) = createBot("u1", "callback_${System.nanoTime()}")
            val chatId = createGroup(botId, listOf("u1", "u2"))
            val messageId = seedServiceMessage(
                chatId = chatId,
                botId = botId,
                content = """card<meta>{"inlineKeyboard":[[{"text":"go","callbackData":"ok"}]]}</meta>""",
            )
            val userToken = client.login("alex@example.com")
            val validBody = """{"messageId":"$messageId","botUserId":"$botId","callbackData":"ok"}"""

            repeat(59) {
                val response = client.userPost("/api/chats/$chatId/bot-callback", userToken, "{}")
                assertEquals(HttpStatusCode.BadRequest, response.status, response.bodyAsText())
            }
            val sixtieth = client.userPost("/api/chats/$chatId/bot-callback", userToken, validBody)
            assertEquals(HttpStatusCode.OK, sixtieth.status, sixtieth.bodyAsText())
            val sixtyFirst = client.userPost("/api/chats/$chatId/bot-callback", userToken, validBody)
            assertEquals(HttpStatusCode.TooManyRequests, sixtyFirst.status, sixtyFirst.bodyAsText())

            val otherUserToken = client.login("alice@example.com")
            val otherUser = client.userPost("/api/chats/$chatId/bot-callback", otherUserToken, validBody)
            assertEquals(HttpStatusCode.OK, otherUser.status, otherUser.bodyAsText())
        }
    }

    @Test
    fun `video animation venue and caption endpoints honor runtime switches`() = withScopedDatabase {
        setDatabaseProperties()
        testApplication {
            application { moduleUnderTest() }
            client.get("/health/live")
            val (botId, botToken) = createBot("u1", "switches_${System.nanoTime()}")
            val chatId = createGroup(botId, listOf("u1"))
            val captionMessageId = seedServiceMessage(
                chatId = chatId,
                botId = botId,
                content = "photo card\nold caption",
                type = "IMAGE",
            )
            val cases = listOf(
                RuntimeSwitchCase(
                    key = RuntimeConfigService.KEY_VIDEO_SEND_ENABLED,
                    error = "video_send_disabled",
                    path = "/api/bot/sendVideo",
                    body = """{"chatId":"$chatId","videoBase64":"AA==","caption":"video"}""",
                ),
                RuntimeSwitchCase(
                    key = RuntimeConfigService.KEY_GIF_SEND_ENABLED,
                    error = "gif_send_disabled",
                    path = "/api/bot/sendAnimation",
                    body = """{"chatId":"$chatId","animationBase64":"AA==","caption":"gif"}""",
                ),
                RuntimeSwitchCase(
                    key = RuntimeConfigService.KEY_STATIC_LOCATION_ENABLED,
                    error = "static_location_disabled",
                    path = "/api/bot/sendVenue",
                    body = """{"chatId":"$chatId","latitude":31.2,"longitude":121.5,"title":"Venue","address":"Addr"}""",
                ),
                RuntimeSwitchCase(
                    key = RuntimeConfigService.KEY_MESSAGE_EDIT_ENABLED,
                    error = "message_edit_disabled",
                    path = "/api/bot/editMessageCaption",
                    body = """{"messageId":"$captionMessageId","caption":"updated"}""",
                ),
            )
            cases.forEach { setRuntimeFlag(it.key, "true") }

            val deniedFailures = mutableListOf<String>()
            cases.forEach { case ->
                setRuntimeFlag(case.key, "false")
                val response = client.botPost(case.path, botToken, case.body)
                val message = runCatching {
                    bodyJson(response.bodyAsText())["error"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                if (response.status != HttpStatusCode.Forbidden || message != case.error) {
                    deniedFailures += "${case.path}: expected 403/${case.error}, got ${response.status}/$message"
                }
            }
            cases.forEach { setRuntimeFlag(it.key, "true") }

            cases.forEach { case ->
                val allowed = client.botPost(case.path, botToken, case.body)
                assertEquals(
                    HttpStatusCode.OK,
                    allowed.status,
                    "${case.path} must remain available when its switch is enabled: ${allowed.bodyAsText()}",
                )
            }
            assertTrue(
                deniedFailures.isEmpty(),
                "missing runtime switch gates:\n" + deniedFailures.joinToString("\n"),
            )
        }
    }

    private data class RuntimeSwitchCase(
        val key: String,
        val error: String,
        val path: String,
        val body: String,
    )
}
