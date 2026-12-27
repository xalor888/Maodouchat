package com.maodouchat.server

import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.create
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **Mini App 入口 URL**：`PUT /api/bots/{botId}/webapp-url` 设置，`POST .../webapp-session` 带出。
 *
 * 之前服务端只能签发 `initData`，却没有地方告诉客户端"小程序该打开哪个地址"——
 * 客户端容器因此无从谈起。这里补上入口 URL 的设置面与带出面。
 */
class BotWebAppUrlRouteTest : ServerAuthzMatrixSupport() {

    private fun createBot(ownerId: String = "u1", username: String): Pair<String, String> {
        val created = runBlocking { BotRepository.create(ownerId, "Bot $username", username, "mini app test bot") }
        assertIs<BotCreateResult.Success>(created)
        return created.bot.id to assertNotNull(created.bot.tokenOnce)
    }

    @Test
    fun `owner sets web app url and session response carries it`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val (botId, _) = createBot(username = "miniapp_owner_bot")

        val putResp = client.putJson("/api/bots/$botId/webapp-url", userToken, """{"url":"https://mini.example.com/app"}""")
        client.expect(putResp, HttpStatusCode.OK, "set webapp url")
        assertTrue(putResp.bodyAsText().contains("https://mini.example.com/app"), putResp.bodyAsText())

        val session = client.post("/api/bots/$botId/webapp-session") {
            header("Authorization", "Bearer $userToken")
        }
        client.expect(session, HttpStatusCode.OK, "issue session")
        val body = bodyJson(session.bodyAsText())
        assertEquals("https://mini.example.com/app", body.string("webAppUrl"), session.bodyAsText())
    }

    @Test
    fun `non owner cannot set web app url`() = testApplication {
        application { moduleUnderTest() }
        val elenaToken = client.login("elena@example.com")
        val (botId, _) = createBot(ownerId = "u1", username = "miniapp_other_bot")

        val putResp = client.putJson("/api/bots/$botId/webapp-url", elenaToken, """{"url":"https://evil.example.com/x"}""")
        assertEquals(HttpStatusCode.Forbidden, putResp.status, putResp.bodyAsText())
    }

    @Test
    fun `http url is rejected and empty body clears it`() = testApplication {
        application { moduleUnderTest() }
        val userToken = client.login("alex@example.com")
        val (botId, _) = createBot(username = "miniapp_validate_bot")

        val bad = client.putJson("/api/bots/$botId/webapp-url", userToken, """{"url":"http://plain.example.com/app"}""")
        assertEquals(HttpStatusCode.BadRequest, bad.status, bad.bodyAsText())

        val ok = client.putJson("/api/bots/$botId/webapp-url", userToken, """{"url":"https://mini.example.com/app"}""")
        client.expect(ok, HttpStatusCode.OK, "set https url")

        // 空 body → 清除入口
        val cleared = client.putJson("/api/bots/$botId/webapp-url", userToken, "")
        client.expect(cleared, HttpStatusCode.OK, "clear webapp url")

        val session = client.post("/api/bots/$botId/webapp-session") {
            header("Authorization", "Bearer $userToken")
        }
        client.expect(session, HttpStatusCode.OK, "issue session after clear")
        assertEquals(JsonNull, bodyJson(session.bodyAsText())["webAppUrl"], session.bodyAsText())
    }
}
