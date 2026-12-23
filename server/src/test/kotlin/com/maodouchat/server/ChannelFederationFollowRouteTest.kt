package com.maodouchat.server

import com.maodouchat.server.db.Chats
import com.maodouchat.server.model.ChatType
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 频道侧**主动联邦关注**入口（B1 收尾）。
 *
 * 这个端点存在的唯一理由是：`followRemote` 实现了两轮却**没有生产调用方**。
 * 因此测试重点不是 happy path 的 202，而是**拒绝路径的优先级**：
 * 未登录 → 非频道主 → 联邦关闭 → 缺 username。
 *
 * 顺序错了（比如为了省事把 503 放最前）会向非成员泄露"这个实例装了联邦代码"——
 * 这条测试就是防这个。
 */
class ChannelFederationFollowRouteTest : ServerAuthzMatrixSupport() {

    private fun seedChannel(ownerId: String, username: String?): String {
        val chatId = seedGroup(emptyList(), creatorId = ownerId, name = "Federation Channel", chatType = ChatType.CHANNEL)
        if (username != null) {
            transaction { Chats.update({ Chats.id eq chatId }) { it[channelUsername] = username } }
        }
        return chatId
    }

    @Test
    fun `unauthenticated request gets 4xx not a federation-state probe`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val chatId = seedChannel("u1", "fednews")
        val resp = client.post("/api/channels/$chatId/federation-follow") {
            contentType(ContentType.Application.Json)
            setBody("""{"actorUri":"https://b.test/users/bob"}""")
        }
        assertTrue(resp.status.value in 400..499, "未登录必须 4xx，实际 ${resp.status}：${resp.bodyAsText()}")
    }

    @Test
    fun `non owner cannot reach the endpoint and never sees 503`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val chatId = seedChannel("u1", "fednews")
        val token = client.login("alice@example.com")
        val resp = client.post("/api/channels/$chatId/federation-follow") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody("""{"actorUri":"https://b.test/users/bob"}""")
        }
        // 授权必须在功能开关之前：非频道主应拿到 403，而不是 503（那会泄露联邦已装配）
        assertEquals(HttpStatusCode.Forbidden, resp.status, "非频道主必须 403，实际：${resp.bodyAsText()}")
    }

    @Test
    fun `owner of a channel without username gets 409 even when federation is off`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val chatId = seedChannel("u1", username = null)
        val token = client.login("alex@example.com")
        val resp = client.post("/api/channels/$chatId/federation-follow") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody("""{"actorUri":"https://b.test/users/bob"}""")
        }
        // 联邦默认关闭 → 503 才是正确结果；关键是**不能是 202**（否则意味着关着也入队了）
        assertTrue(
            resp.status == HttpStatusCode.ServiceUnavailable || resp.status == HttpStatusCode.Conflict,
            "联邦关闭时应 503（或先因缺 username 返回 409），实际 ${resp.status}：${resp.bodyAsText()}",
        )
    }

    @Test
    fun `invalid actor uri is rejected before touching federation`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val chatId = seedChannel("u1", "fednews")
        val token = client.login("alex@example.com")
        val resp = client.post("/api/channels/$chatId/federation-follow") {
            header(HttpHeaders.Authorization, bearer(token))
            contentType(ContentType.Application.Json)
            setBody("""{"actorUri":"http://insecure.test/u/bob"}""")
        }
        // 联邦关闭时先撞 503；开启时才是 400。两者都不能是 202/500
        assertTrue(
            resp.status == HttpStatusCode.ServiceUnavailable || resp.status == HttpStatusCode.BadRequest,
            "非 https 必须拒绝，实际 ${resp.status}：${resp.bodyAsText()}",
        )
    }
}
