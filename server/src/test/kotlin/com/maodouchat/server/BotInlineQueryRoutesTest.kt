package com.maodouchat.server

import com.maodouchat.server.db.BotCommandLogs
import com.maodouchat.server.plugins.BotInlineQueryRegistry
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotDto
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.setEnabled
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class BotInlineQueryRoutesTest : ServerAuthzMatrixSupport() {

    private lateinit var now: AtomicLong

    @BeforeEach
    fun setUp() {
        BotInlineQueryRegistry.clearForTest()
        now = AtomicLong(System.currentTimeMillis())
        BotInlineQueryRegistry.setClockForTest { now.get() }
    }

    @AfterEach
    fun tearDown() {
        BotInlineQueryRegistry.clearForTest()
    }

    private fun createBot(ownerId: String = "u1", username: String): Pair<BotDto, String> {
        val created = runBlocking { BotRepository.create(ownerId, "Bot $username", username, "inline test bot") }
        assertIs<BotCreateResult.Success>(created)
        val token = assertNotNull(created.bot.tokenOnce)
        return created.bot to token
    }

    @Test
    fun `end to end inline query flow from user POST to getUpdates answer and READY GET`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Inline Query Group")
        val (bot, botToken) = createBot(username = "inline_e2e_bot")

        val postResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"hello world"}""",
        )
        client.expect(postResp, HttpStatusCode.OK, "user POST inline-query")
        val postJson = bodyJson(postResp.bodyAsText())
        assertEquals(true, postJson["ok"]?.jsonPrimitive?.content?.toBoolean())
        val iqId = assertNotNull(postJson.string("inlineQueryId"))
        assertTrue(iqId.startsWith("iq_") && iqId.length == 19, "unexpected inlineQueryId: $iqId")

        val pendingResp = client.getAuth("/api/chats/$chatId/inline-query/$iqId", userToken)
        client.expect(pendingResp, HttpStatusCode.OK, "user GET PENDING")
        val pendingJson = bodyJson(pendingResp.bodyAsText())
        assertEquals("PENDING", pendingJson.string("status"))
        assertEquals(0, pendingJson["results"]?.jsonArray?.size)

        val updatesResp = client.get("/api/bot/getUpdates") {
            header("X-Bot-Token", botToken)
        }
        client.expect(updatesResp, HttpStatusCode.OK, "bot getUpdates")
        val updates = bodyJson(updatesResp.bodyAsText())["updates"]?.jsonArray.orEmpty()
        assertEquals(1, updates.size)
        val payload = updates.single().jsonObject["payload"]?.jsonObject
        assertEquals("inline_query", payload?.string("update_type"))
        val iqPayload = payload?.get("inline_query")?.jsonObject
        assertEquals(iqId, iqPayload?.string("id"))
        assertEquals("u1", iqPayload?.string("from"))
        assertEquals(chatId, iqPayload?.string("chatId"))
        assertEquals("hello world", iqPayload?.string("query"))

        val answerResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "inlineQueryId": "$iqId",
                  "cacheTime": 10,
                  "results": [
                    {"id":"r1","title":"Result 1","description":"Desc 1","inputMessageText":"Sent 1"},
                    {"id":"r2","title":"Result 2","inputMessageText":"Sent 2"}
                  ]
                }
                """.trimIndent(),
            )
        }
        client.expect(answerResp, HttpStatusCode.OK, "bot answerInlineQuery")
        val answerJson = bodyJson(answerResp.bodyAsText())
        assertEquals(true, answerJson["ok"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals(iqId, answerJson.string("inlineQueryId"))
        assertEquals(2, answerJson["count"]?.jsonPrimitive?.int)

        val readyResp = client.getAuth("/api/chats/$chatId/inline-query/$iqId", userToken)
        client.expect(readyResp, HttpStatusCode.OK, "user GET READY")
        val readyJson = bodyJson(readyResp.bodyAsText())
        assertEquals("READY", readyJson.string("status"))
        assertEquals(2, readyJson["count"]?.jsonPrimitive?.int)
        val items = readyJson["results"]?.jsonArray.orEmpty()
        assertEquals(2, items.size)
        assertEquals("Result 1", items[0].jsonObject.string("title"))
        assertEquals("Desc 1", items[0].jsonObject.string("description"))
        assertEquals("Sent 1", items[0].jsonObject.string("inputMessageText"))
        assertEquals("Result 2", items[1].jsonObject.string("title"))
        assertEquals(null, items[1].jsonObject.string("description"))
        assertEquals("Sent 2", items[1].jsonObject.string("inputMessageText"))

        val logged = transaction {
            BotCommandLogs.selectAll().where {
                (BotCommandLogs.botId eq bot.id) and (BotCommandLogs.command eq "answerInlineQuery")
            }.count()
        }
        assertEquals(1L, logged)
    }

    @Test
    fun `other user and wrong chat get 403 on GET`() = testApplication {
        application { moduleUnderTest() }
        val ownerToken = client.login("alex@example.com")
        val memberToken = client.login("alice@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Authz Inline Group")
        val otherChatId = seedGroup(listOf("u2"), name = "Other Inline Group")
        val (bot, _) = createBot(username = "inline_authz_bot")

        val postResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            ownerToken,
            """{"botId":"${bot.id}","query":""}""",
        )
        client.expect(postResp, HttpStatusCode.OK, "create inline query")
        val iqId = assertNotNull(bodyJson(postResp.bodyAsText()).string("inlineQueryId"))

        val otherUserGet = client.getAuth("/api/chats/$chatId/inline-query/$iqId", memberToken)
        client.expect(otherUserGet, HttpStatusCode.Forbidden, "non-owner GET must be 403")

        val wrongChatGet = client.getAuth("/api/chats/$otherChatId/inline-query/$iqId", ownerToken)
        client.expect(wrongChatGet, HttpStatusCode.Forbidden, "wrong chatId GET must be 403")
    }

    @Test
    fun `expired query returns 404 on both GET and answerInlineQuery`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u2"), name = "TTL Group")
        val (bot, botToken) = createBot(username = "inline_ttl_bot")

        val postResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"temp"}""",
        )
        client.expect(postResp, HttpStatusCode.OK, "create query")
        val iqId = assertNotNull(bodyJson(postResp.bodyAsText()).string("inlineQueryId"))

        now.addAndGet(BotInlineQueryRegistry.TTL_MS)

        val getResp = client.getAuth("/api/chats/$chatId/inline-query/$iqId", userToken)
        client.expect(getResp, HttpStatusCode.NotFound, "expired GET must be 404")
        assertEquals("inline query not found", bodyJson(getResp.bodyAsText()).string("error"))

        val ansResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody("""{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","inputMessageText":"M"}]}""")
        }
        client.expect(ansResp, HttpStatusCode.NotFound, "expired answer must be 404")
        assertEquals("inline query not found", bodyJson(ansResp.bodyAsText()).string("error"))
    }

    @Test
    fun `answerInlineQuery enforces ownership conflict and results validation`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Validation Group")
        val (botA, tokenA) = createBot(username = "inline_val_bot_a")
        val (_, tokenB) = createBot(username = "inline_val_bot_b")

        val postResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${botA.id}","query":"validate"}""",
        )
        client.expect(postResp, HttpStatusCode.OK, "create query")
        val iqId = assertNotNull(bodyJson(postResp.bodyAsText()).string("inlineQueryId"))

        val wrongBotResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", tokenB)
            contentType(ContentType.Application.Json)
            setBody("""{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","inputMessageText":"M"}]}""")
        }
        client.expect(wrongBotResp, HttpStatusCode.Forbidden, "wrong bot must be 403")
        assertEquals("forbidden", bodyJson(wrongBotResp.bodyAsText()).string("error"))

        val invalidBodies = listOf(
            """{"inlineQueryId":"$iqId","results":"not-an-array"}""",
            """{"inlineQueryId":"$iqId","results":[]}""",
            """{"inlineQueryId":"$iqId","results":[${(1..33).joinToString(",") { """{"id":"r$it","title":"T","inputMessageText":"M"}""" }}]}""",
            """{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"","inputMessageText":"M"}]}""",
            """{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"${"t".repeat(201)}","inputMessageText":"M"}]}""",
            """{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","description":"${"d".repeat(501)}","inputMessageText":"M"}]}""",
            """{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","inputMessageText":""}]}""",
            """{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","inputMessageText":"${"m".repeat(4097)}"}]}""",
        )
        invalidBodies.forEach { bad ->
            val resp = client.post("/api/bot/answerInlineQuery") {
                header("X-Bot-Token", tokenA)
                contentType(ContentType.Application.Json)
                setBody(bad)
            }
            client.expect(resp, HttpStatusCode.BadRequest, "invalid results must be 400")
            assertEquals("invalid results", bodyJson(resp.bodyAsText()).string("error"))
        }

        val okResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", tokenA)
            contentType(ContentType.Application.Json)
            setBody("""{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"Ok","inputMessageText":"Body"}]}""")
        }
        client.expect(okResp, HttpStatusCode.OK, "valid answer")

        val dupResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", tokenA)
            contentType(ContentType.Application.Json)
            setBody("""{"inlineQueryId":"$iqId","results":[{"id":"r2","title":"Dup","inputMessageText":"Body"}]}""")
        }
        client.expect(dupResp, HttpStatusCode.Conflict, "duplicate answer must be 409")
        assertEquals("inline query already answered", bodyJson(dupResp.bodyAsText()).string("error"))
    }

    @Test
    fun `POST validates bot state membership query length and rate limit`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val outsiderToken = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Limits Group")
        val (disabledBot, _) = createBot(username = "inline_disabled_bot")
        runBlocking { BotRepository.setEnabled(disabledBot.id, "u1", false) }
        val (activeBot, _) = createBot(username = "inline_active_bot")

        val outsiderResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            outsiderToken,
            """{"botId":"${activeBot.id}","query":"hi"}""",
        )
        client.expect(outsiderResp, HttpStatusCode.Forbidden, "non-member POST must be 403")
        assertEquals("无权访问该聊天", bodyJson(outsiderResp.bodyAsText()).string("error"))

        val missingBotResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"bot_does_not_exist","query":"hi"}""",
        )
        client.expect(missingBotResp, HttpStatusCode.NotFound, "missing bot must be 404")
        assertEquals("bot not found", bodyJson(missingBotResp.bodyAsText()).string("error"))

        val disabledResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${disabledBot.id}","query":"hi"}""",
        )
        client.expect(disabledResp, HttpStatusCode.Forbidden, "disabled bot must be 403")
        assertEquals("bot disabled", bodyJson(disabledResp.bodyAsText()).string("error"))

        val tooLongResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${activeBot.id}","query":"${"x".repeat(257)}"}""",
        )
        client.expect(tooLongResp, HttpStatusCode.BadRequest, "query > 256 must be 400")

        // Already consumed 3 permits above (missingBot, disabledBot, tooLong); hit 30/min cap.
        var got429 = false
        repeat(35) {
            val r = client.postJson(
                "/api/chats/$chatId/inline-query",
                userToken,
                """{"botId":"${activeBot.id}","query":"r$it"}""",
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
    fun `lite profile registers user inline query routes but hides bot answer route`() = testApplication {
        val previous = System.getProperty("SERVER_PROFILE")
        System.setProperty("SERVER_PROFILE", "lite")
        try {
            application { moduleUnderTest() }
            val userToken = client.login("alex@example.com")
            val chatId = seedGroup(listOf("u2"), name = "Lite Group")
            val (bot, botToken) = createBot(username = "inline_lite_bot")

            val postResp = client.postJson(
                "/api/chats/$chatId/inline-query",
                userToken,
                """{"botId":"${bot.id}","query":"lite"}""",
            )
            client.expect(postResp, HttpStatusCode.OK, "user POST must work in lite profile")
            val iqId = assertNotNull(bodyJson(postResp.bodyAsText()).string("inlineQueryId"))

            val getResp = client.getAuth("/api/chats/$chatId/inline-query/$iqId", userToken)
            client.expect(getResp, HttpStatusCode.OK, "user GET must work in lite profile")
            assertEquals("PENDING", bodyJson(getResp.bodyAsText()).string("status"))

            val botAnswerResp = client.post("/api/bot/answerInlineQuery") {
                header("X-Bot-Token", botToken)
                contentType(ContentType.Application.Json)
                setBody("""{"inlineQueryId":"$iqId","results":[{"id":"r1","title":"T","inputMessageText":"M"}]}""")
            }
            assertEquals(HttpStatusCode.NotFound, botAnswerResp.status, "bot answer route should not be mounted in lite profile")
        } finally {
            if (previous == null) System.clearProperty("SERVER_PROFILE") else System.setProperty("SERVER_PROFILE", previous)
        }
    }

    @Test
    fun `offset is forwarded to the bot and nextOffset is returned on READY`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Inline Offset Group")
        val (bot, botToken) = createBot(username = "inline_offset_bot")

        val postResp = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"paged","offset":"cursor-1"}""",
        )
        client.expect(postResp, HttpStatusCode.OK, "user POST inline-query with offset")
        val iqId = assertNotNull(bodyJson(postResp.bodyAsText()).string("inlineQueryId"))

        val updates = bodyJson(
            client.get("/api/bot/getUpdates") { header("X-Bot-Token", botToken) }.bodyAsText()
        )["updates"]?.jsonArray.orEmpty()
        val iqPayload = updates.single().jsonObject["payload"]?.jsonObject?.get("inline_query")?.jsonObject
        assertEquals("cursor-1", iqPayload?.string("offset"), "bot 必须收到客户端带来的 offset")

        val answerResp = client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody(
                """{"inlineQueryId":"$iqId","nextOffset":"cursor-2","results":[{"id":"r1","title":"R1","inputMessageText":"M1"}]}"""
            )
        }
        client.expect(answerResp, HttpStatusCode.OK, "bot answer with nextOffset")

        val ready = bodyJson(client.getAuth("/api/chats/$chatId/inline-query/$iqId", userToken).bodyAsText())
        assertEquals("READY", ready.string("status"))
        assertEquals("cursor-2", ready.string("nextOffset"), "READY 响应必须带回 nextOffset")

        // 没给 nextOffset 的应答 → 响应里不应出现该键（客户端据此判断"没有下一页"）
        val post2 = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"paged-2"}""",
        )
        val iqId2 = assertNotNull(bodyJson(post2.bodyAsText()).string("inlineQueryId"))
        client.post("/api/bot/answerInlineQuery") {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody("""{"inlineQueryId":"$iqId2","results":[{"id":"r1","title":"R1","inputMessageText":"M1"}]}""")
        }
        val ready2 = bodyJson(client.getAuth("/api/chats/$chatId/inline-query/$iqId2", userToken).bodyAsText())
        assertEquals("READY", ready2.string("status"))
        assertEquals(null, ready2.string("nextOffset"), "未给 nextOffset 时响应不应带该键")

        // 非法类型 / 超长 → 400
        val badType = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"x","offset":123}""",
        )
        assertEquals(HttpStatusCode.BadRequest, badType.status, "offset 非字符串必须 400")
        val tooLong = client.postJson(
            "/api/chats/$chatId/inline-query",
            userToken,
            """{"botId":"${bot.id}","query":"x","offset":"${"a".repeat(65)}"}""",
        )
        assertEquals(HttpStatusCode.BadRequest, tooLong.status, "offset 超长必须 400")
    }
}
