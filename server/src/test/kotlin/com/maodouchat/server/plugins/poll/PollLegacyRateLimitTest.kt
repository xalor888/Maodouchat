package com.maodouchat.server.plugins.poll

import com.maodouchat.server.ServerAuthzMatrixSupport
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * legacy 投票**写端点**的限流。
 *
 * 为什么补它：`plugins/poll` 里其余同类端点都有配额（`chain_create` 10 / `pk_create` 10 /
 * `checkin` 20 / `chain_join` 30 / `pk_vote` 30），唯独 `POST /api/chats/{chatId}/polls`
 * （创建投票）、`/api/polls/{id}/vote`、`/api/polls/{id}/close` **一条都没有**——
 * 而创建投票恰恰是本模块最贵的动作：一条投票会**生成消息并扇出广播给全群成员**。
 * 全局限流（`USER_RATE_LIMIT_PER_MINUTE`）默认 4000/min，对这种扇出放大不构成有效约束。
 *
 * 断言只钉一件事：**配额被消耗到上限后会拿到 429**（不关心前几次是成功还是参数错误——
 * 限流在校验之后、落库之前，所以"前 10 次无论结果如何都不该是 429"）。
 */
class PollLegacyRateLimitTest : ServerAuthzMatrixSupport() {

    private val validBody =
        """{"question":"q1","options":["a","b"],"multi":false,"anonymous":true}"""

    @Test
    fun `creating polls is rate limited per user and chat`() = testApplication {
        application { moduleUnderTest() }
        startApplication()
        val chatId = seedGroup(participantIds = listOf("u2"))
        val token = client.login("alex@example.com")

        val statuses = (1..11).map { i ->
            client.post("/api/chats/$chatId/polls") {
                header(HttpHeaders.Authorization, bearer(token))
                contentType(ContentType.Application.Json)
                setBody(validBody)
            }.status
        }

        assertTrue(
            statuses.take(10).none { it == HttpStatusCode.TooManyRequests },
            "前 10 次不该被限流（配额 10/min）：$statuses",
        )
        assertEquals(
            HttpStatusCode.TooManyRequests,
            statuses.last(),
            "第 11 次必须 429 —— 创建投票会扇出广播给全群，必须有配额：$statuses",
        )
    }
}
