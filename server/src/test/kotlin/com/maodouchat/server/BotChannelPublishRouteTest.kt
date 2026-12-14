package com.maodouchat.server

import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * P1-SRV-01：频道发布权限必须由 ServiceMessageRepository 兜底，不能只靠 sendMessage
 * 路由上的 owner 检查。媒体/贴纸/投票/转发等 Bot 端点统一返回 403 + CHANNEL_READ_ONLY。
 */
class BotChannelPublishRouteTest : ServerAuthzMatrixSupport() {

    @Test
    fun `channel publish gate covers sendMessage media sticker poll and forward`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val botResponse = client.post("/api/bots") {
            header(HttpHeaders.Authorization, bearer(owner))
            contentType(ContentType.Application.Json)
            setBody(
                """{"name":"Channel Gate Bot","username":"channel_gate_${UUID.randomUUID().toString().take(8)}"}""",
            )
        }
        client.expect(botResponse, HttpStatusCode.OK, "创建频道门禁 Bot")
        val botJson = bodyJson(botResponse.bodyAsText())
        val botId = botJson["id"]!!.jsonPrimitive.content
        val botToken = botJson["tokenOnce"]!!.jsonPrimitive.content

        val channel = seedGroup(listOf(botId), creatorId = "u1", name = "Gate Channel", chatType = "CHANNEL")
        val ownedChannel = seedGroup(emptyList(), creatorId = botId, name = "Owned Channel", chatType = "CHANNEL")
        val adminChannel = seedGroup(listOf(botId), creatorId = "u1", name = "Admin Channel", chatType = "CHANNEL")
        client.promoteToAdmin(owner, adminChannel, botId)
        val group = seedGroup(listOf(botId), creatorId = "u1", name = "Gate Group", chatType = "GROUP")

        suspend fun botPost(path: String, body: String): HttpResponse = client.post(path) {
            header("X-Bot-Token", botToken)
            contentType(ContentType.Application.Json)
            setBody(body)
        }

        val source = botPost("/api/bot/sendMessage", """{"chatId":"$group","text":"source"}""")
        client.expect(source, HttpStatusCode.OK, "普通群 Bot 先写入一条可转发消息")
        val sourceId = bodyJson(source.bodyAsText())["messageId"]!!.jsonPrimitive.content

        val denied = listOf(
            "/api/bot/sendSticker" to """{"chatId":"$channel","emoji":"👍","pack":"gate"}""",
            "/api/bot/sendPhoto" to """{"chatId":"$channel","photoBase64":"cGhvdG8="}""",
            "/api/bot/sendPoll" to """{"chatId":"$channel","question":"Q","options":["A","B"]}""",
            "/api/bot/forwardMessage" to """{"fromChatId":"$group","chatId":"$channel","messageId":"$sourceId"}""",
            "/api/bot/sendMessage" to """{"chatId":"$channel","text":"blocked"}""",
        )
        denied.forEach { (path, body) ->
            val response = botPost(path, body)
            client.expect(response, HttpStatusCode.Forbidden, "$path 非频道主 Bot")
            assertEquals(
                "CHANNEL_READ_ONLY",
                bodyJson(response.bodyAsText()).code(),
                "$path 必须返回稳定错误码: ${response.bodyAsText()}",
            )
        }

        client.expect(botPost("/api/bot/sendMessage", """{"chatId":"$ownedChannel","text":"owner"}"""), HttpStatusCode.OK, "频道主 Bot sendMessage")
        client.expect(botPost("/api/bot/sendSticker", """{"chatId":"$ownedChannel","emoji":"👍"}"""), HttpStatusCode.OK, "频道主 Bot sendSticker")
        client.expect(botPost("/api/bot/sendMessage", """{"chatId":"$adminChannel","text":"admin"}"""), HttpStatusCode.OK, "频道管理员 Bot sendMessage")
        client.expect(botPost("/api/bot/sendSticker", """{"chatId":"$adminChannel","emoji":"👍"}"""), HttpStatusCode.OK, "频道管理员 Bot sendSticker")
        client.expect(botPost("/api/bot/sendMessage", """{"chatId":"$group","text":"group"}"""), HttpStatusCode.OK, "普通群成员 Bot sendMessage")
        client.expect(botPost("/api/bot/sendSticker", """{"chatId":"$group","emoji":"👍"}"""), HttpStatusCode.OK, "普通群成员 Bot sendSticker")
    }
}
