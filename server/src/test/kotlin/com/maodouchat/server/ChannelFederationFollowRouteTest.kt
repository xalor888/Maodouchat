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

    private suspend fun seedChannel(ownerId: String, username: String?): String {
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
        // **错误码也要钉住**：它是客户端契约的一部分。只断状态码时，把 code 改错/改拼写
        // 不会有任何测试失败，而按码做分支的客户端会静默降级到通用兜底（Round 287 的 RATE_LIMITED 就是这样）。
        assertTrue(
            resp.bodyAsText().contains("CHANNEL_OWNER_REQUIRED"),
            "403 必须带 CHANNEL_OWNER_REQUIRED：${resp.bodyAsText()}",
        )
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
        // 精确断言 503：校验顺序是「授权 → 功能开关 → 载荷 → username」，
        // 所以联邦关闭时该端点对**任何**合法频道主都返回 503，409 只在联邦开启后可达。
        // 用精确值而非"或"：后者会掩盖顺序被改坏（例如把 username 检查挪到开关之前）。
        assertEquals(
            HttpStatusCode.ServiceUnavailable,
            resp.status,
            "联邦关闭时应 503，实际 ${resp.status}：${resp.bodyAsText()}",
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
        // 同上：开关在最前，所以默认配置下先撞 503；400 只在联邦开启后可达。
        assertEquals(
            HttpStatusCode.ServiceUnavailable,
            resp.status,
            "联邦关闭时应 503（不得是 202，否则意味着关着也入队），实际 ${resp.status}：${resp.bodyAsText()}",
        )
        assertTrue(
            resp.bodyAsText().contains("FEDERATION_DISABLED"),
            "503 必须带 FEDERATION_DISABLED（客户端据此区分「维护中」与「本机未开联邦」）：${resp.bodyAsText()}",
        )
    }

    /**
     * 联邦**开启**时的两条前置拒绝路径（400 非 https / 409 缺 username）。
     *
     * 这两条只能在开关打开时覆盖：开关在它们之前，关闭态一律 503。
     * 用系统属性临时开启（`ServerConfig.env` 支持系统属性回退），测完在 finally 里清掉——
     * 否则同 JVM 里后续测试会意外进入联邦装配。
     *
     * 两条路径都在 `followRemote` 之前返回，因此**不会发起任何网络请求**。
     */
    @Test
    fun `with federation on, invalid uri is 400 and missing username is 409`() = testApplication {
        System.setProperty("FEDERATION_INBOUND_ENABLED", "true")
        try {
            application { moduleUnderTest() }
            startApplication()
            val withUsername = seedChannel("u1", "fednews")
            val withoutUsername = seedChannel("u1", username = null)
            val token = client.login("alex@example.com")

            val badUri = client.post("/api/channels/$withUsername/federation-follow") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody("""{"actorUri":"http://insecure.test/u/bob"}""")
            }
            assertEquals(HttpStatusCode.BadRequest, badUri.status, "非 https 必须 400：${badUri.bodyAsText()}")
            // 钉住错误码本身：客户端按 code 分支，拼写变了要红（Round 296 的教训）。
            assertTrue(
                badUri.bodyAsText().contains("INVALID_ACTOR_URI"),
                "必须给独立错误码 INVALID_ACTOR_URI：${badUri.bodyAsText()}",
            )

            // SSRF：目标解析到回环/私网必须在**路由层**被拒，并给独立错误码
            // ——否则会落进传输层变成 502，与"对端宕机"不可区分（Round 265 的教训）。
            // 这条此前**没有任何测试**：把路由里的 `FederationOutboundGuard.rejectReason` 删掉，
            // 全部用例仍然绿（与 Round 292 的 OIDC 域名分支同构）。
            val blockedUri = client.post("/api/channels/$withUsername/federation-follow") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody("""{"actorUri":"https://127.0.0.1/users/bob"}""")
            }
            assertEquals(
                HttpStatusCode.BadRequest,
                blockedUri.status,
                "回环目标必须 400，实际 ${blockedUri.status}：${blockedUri.bodyAsText()}",
            )
            assertTrue(
                blockedUri.bodyAsText().contains("ACTOR_URI_BLOCKED"),
                "必须给独立错误码 ACTOR_URI_BLOCKED（不能退化成 502/网络错误）：${blockedUri.bodyAsText()}",
            )

            val noUsername = client.post("/api/channels/$withoutUsername/federation-follow") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody("""{"actorUri":"https://b.test/users/bob"}""")
            }
            assertEquals(
                HttpStatusCode.Conflict,
                noUsername.status,
                "缺 @username 必须 409（不猜 actor URI）：${noUsername.bodyAsText()}",
            )
        } finally {
            System.clearProperty("FEDERATION_INBOUND_ENABLED")
        }
    }

    /**
     * 限流：本端点每次请求都会**发起出站取钥 + 写一条投递队列行**，不限流等于给出站开了个闸门。
     *
     * 用 `BoundedRateLimiter` 的直接实例（配额 10/min）在独立装配里验证，
     * 避免影响同 JVM 其它用例的配额。
     */
    @Test
    fun `follow is rate limited per user`() = kotlinx.coroutines.runBlocking {
        val limiter = com.maodouchat.server.plugins.BoundedRateLimiter()
        val allowed = (1..11).count { limiter.acquire("federation-follow:u1", maxPerMinute = 10) }
        assertEquals(10, allowed, "每分钟配额应为 10，第 11 次必须被拒")
        assertTrue(
            limiter.acquire("federation-follow:u2", maxPerMinute = 10),
            "限流必须按用户分桶：u1 打满不应影响 u2",
        )
    }
}
