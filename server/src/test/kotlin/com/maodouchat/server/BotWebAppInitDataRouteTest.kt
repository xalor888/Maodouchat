package com.maodouchat.server

import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.plugins.WebAppInitData
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.setEnabled
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotWebAppInitDataRouteTest : ServerAuthzMatrixSupport() {

    private lateinit var now: AtomicLong

    @BeforeEach
    fun setUp() {
        now = AtomicLong(System.currentTimeMillis())
        WebAppInitData.setClockForTest { now.get() }
    }

    @AfterEach
    fun tearDown() {
        WebAppInitData.resetClockForTest()
    }

    private fun createBot(ownerId: String = "u1", username: String): Pair<BotDto, String> {
        val created = runBlocking { BotRepository.create(ownerId, "Bot $username", username, "webapp test bot") }
        assertIs<BotCreateResult.Success>(created)
        val token = assertNotNull(created.bot.tokenOnce)
        return created.bot to token
    }

    @Test
    fun `user issues webapp session and matching bot verifies initData with command log`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u2"), name = "WebApp Group")
        val (bot, botToken) = createBot(username = "webapp_e2e_bot")

        // With chatId
        val issueResp = client.postJson(
            "/api/bots/${bot.id}/webapp-session",
            userToken,
            """{"chatId":"$chatId"}""",
        )
        client.expect(issueResp, HttpStatusCode.OK, "issue webapp session with chatId")
        val issueJson = bodyJson(issueResp.bodyAsText())
        assertEquals(true, issueJson["ok"]?.jsonPrimitive?.content?.toBoolean())
        val initData = assertNotNull(issueJson.string("initData"))
        val expiresAt = assertNotNull(issueJson["expiresAt"]?.jsonPrimitive?.long)
        assertEquals(now.get() + WebAppInitData.DEFAULT_TTL_MS, expiresAt)
        assertEquals(bot.id, issueJson.string("botId"))
        assertEquals("u1", issueJson.string("userId"))

        val verifyResp = client.post("/api/bot/verifyWebAppInitData") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody("""{"initData":"$initData"}""")
        }
        client.expect(verifyResp, HttpStatusCode.OK, "bot verify webapp initData")
        val verifyJson = bodyJson(verifyResp.bodyAsText())
        assertEquals(true, verifyJson["ok"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals("u1", verifyJson.string("userId"))
        assertEquals(chatId, verifyJson.string("chatId"))
        assertEquals(bot.id, verifyJson.string("botId"))
        assertEquals(now.get(), verifyJson["issuedAt"]?.jsonPrimitive?.long)
        assertEquals(expiresAt, verifyJson["expiresAt"]?.jsonPrimitive?.long)

        // Without chatId (empty body allowed)
        val issueNoChatResp = client.post("/api/bots/${bot.id}/webapp-session") {
            header("Authorization", "Bearer $userToken")
        }
        client.expect(issueNoChatResp, HttpStatusCode.OK, "issue webapp session without body")
        val initDataNoChat = assertNotNull(bodyJson(issueNoChatResp.bodyAsText()).string("initData"))
        val verifyNoChatResp = client.post("/api/bot/verifyWebAppInitData") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody("""{"initData":"$initDataNoChat"}""")
        }
        client.expect(verifyNoChatResp, HttpStatusCode.OK, "verify initData without chatId")
        assertEquals(JsonNull, bodyJson(verifyNoChatResp.bodyAsText())["chatId"])

        val logCount = transaction {
            BotCommandLogs.selectAll().where {
                (BotCommandLogs.botId eq bot.id) and (BotCommandLogs.command eq "verifyWebAppInitData")
            }.count()
        }
        assertEquals(2L, logCount, "verifyWebAppInitData should be recorded in BotCommandLogs")
    }

    @Test
    fun `other bot cannot verify initData and receives 403`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val (targetBot, _) = createBot(username = "webapp_target_bot")
        val (_, otherBotToken) = createBot(username = "webapp_other_bot")

        val issueResp = client.postJson("/api/bots/${targetBot.id}/webapp-session", userToken, "{}")
        client.expect(issueResp, HttpStatusCode.OK, "issue session for targetBot")
        val initData = assertNotNull(bodyJson(issueResp.bodyAsText()).string("initData"))

        val verifyResp = client.post("/api/bot/verifyWebAppInitData") {
            header("X-Bot-Token", otherBotToken)
            contentType(ContentType.Application.Json)
            setBody("""{"initData":"$initData"}""")
        }
        client.expect(verifyResp, HttpStatusCode.Forbidden, "other bot must be rejected with 403")
        assertEquals("forbidden", bodyJson(verifyResp.bodyAsText()).string("error"))
    }

    @Test
    fun `expired initData returns 410`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val (bot, botToken) = createBot(username = "webapp_exp_bot")

        val issueResp = client.postJson("/api/bots/${bot.id}/webapp-session", userToken, "{}")
        client.expect(issueResp, HttpStatusCode.OK, "issue session")
        val initData = assertNotNull(bodyJson(issueResp.bodyAsText()).string("initData"))

        now.addAndGet(WebAppInitData.DEFAULT_TTL_MS)

        val verifyResp = client.post("/api/bot/verifyWebAppInitData") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody("""{"initData":"$initData"}""")
        }
        client.expect(verifyResp, HttpStatusCode.Gone, "expired initData must return 410")
        assertEquals("initData expired", bodyJson(verifyResp.bodyAsText()).string("error"))
    }

    @Test
    fun `invalid verify bodies and tampered signatures return 400`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val (bot, botToken) = createBot(username = "webapp_bad_bot")

        val issueResp = client.postJson("/api/bots/${bot.id}/webapp-session", userToken, "{}")
        client.expect(issueResp, HttpStatusCode.OK, "issue valid session")
        val valid = assertNotNull(bodyJson(issueResp.bodyAsText()).string("initData"))
        val tampered = valid.dropLast(1) + if (valid.last() == 'A') 'B' else 'A'

        val badBodies = listOf(
            "not-json",
            "{}",
            """{"initData":""}""",
            """{"initData":123}""",
            """{"initData":"onlyonepart"}""",
            """{"initData":"$tampered"}""",
            """{"initData":"$valid "}""",
        )
        for (bad in badBodies) {
            val resp = client.post("/api/bot/verifyWebAppInitData") {
                header("X-Bot-Token", botToken)
                contentType(ContentType.Application.Json)
                setBody(bad)
            }
            client.expect(resp, HttpStatusCode.BadRequest, "bad verify body must be 400: $bad")
        }
    }

    @Test
    fun `session route checks chat membership bot state and rate limit`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val outsiderToken = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "WebApp Access Group")
        val (disabledBot, _) = createBot(username = "webapp_disabled_bot")
        runBlocking { BotRepository.setEnabled(disabledBot.id, "u1", false) }
        val (activeBot, _) = createBot(username = "webapp_active_bot")

        val outsiderResp = client.postJson(
            "/api/bots/${activeBot.id}/webapp-session",
            outsiderToken,
            """{"chatId":"$chatId"}""",
        )
        client.expect(outsiderResp, HttpStatusCode.Forbidden, "non-member chatId must be 403")
        assertEquals("无权访问该聊天", bodyJson(outsiderResp.bodyAsText()).string("error"))

        val invalidChatResp = client.postJson(
            "/api/bots/${activeBot.id}/webapp-session",
            userToken,
            """{"chatId":"   "}""",
        )
        client.expect(invalidChatResp, HttpStatusCode.BadRequest, "blank chatId must be 400")

        val missingBotResp = client.postJson(
            "/api/bots/bot_does_not_exist/webapp-session",
            userToken,
            "{}",
        )
        client.expect(missingBotResp, HttpStatusCode.NotFound, "missing bot must be 404")
        assertEquals("bot not found", bodyJson(missingBotResp.bodyAsText()).string("error"))

        val disabledResp = client.postJson(
            "/api/bots/${disabledBot.id}/webapp-session",
            userToken,
            "{}",
        )
        client.expect(disabledResp, HttpStatusCode.Forbidden, "disabled bot must be 403")
        assertEquals("bot disabled", bodyJson(disabledResp.bodyAsText()).string("error"))

        var got429 = false
        repeat(35) {
            val r = client.postJson(
                "/api/bots/${activeBot.id}/webapp-session",
                userToken,
                "{}",
            )
            if (r.status == HttpStatusCode.TooManyRequests) {
                assertEquals("操作过于频繁，请稍后再试", bodyJson(r.bodyAsText()).string("error"))
                got429 = true
                return@repeat
            }
            client.expect(r, HttpStatusCode.OK, "within rate limit #$it")
        }
        assertTrue(got429, "expected 429 after 30 requests per minute")
    }

    @Test
    fun `lite profile registers user webapp session route but hides bot verify route`() = testApplication {
        val previous = System.getProperty("SERVER_PROFILE")
        System.setProperty("SERVER_PROFILE", "lite")
        try {
            application { moduleUnderTest() }
            val userToken = client.login("alex@example.com")
            val (bot, botToken) = createBot(username = "webapp_lite_bot")

            val issueResp = client.postJson(
                "/api/bots/${bot.id}/webapp-session",
                userToken,
                "{}",
            )
            client.expect(issueResp, HttpStatusCode.OK, "user webapp-session must work in lite profile")
            val initData = assertNotNull(bodyJson(issueResp.bodyAsText()).string("initData"))

            val verifyResp = client.post("/api/bot/verifyWebAppInitData") {
                header("X-Bot-Token", botToken)
                contentType(ContentType.Application.Json)
                setBody("""{"initData":"$initData"}""")
            }
            assertEquals(HttpStatusCode.NotFound, verifyResp.status, "bot verify route should not be mounted in lite profile")
        } finally {
            if (previous == null) System.clearProperty("SERVER_PROFILE") else System.setProperty("SERVER_PROFILE", previous)
        }
    }
}
