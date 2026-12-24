package com.maodouchat.server

import com.maodouchat.server.db.Users
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「禁言」的**执行侧**覆盖（此前为零）。
 *
 * ## 为什么这条比"封禁"更值得测
 * 封禁（`suspendedUntil`）在**认证层**就会让 token 失效（`isAccessTokenAllowed` 返回 false → 401），
 * 所以既有的封禁用例只能断言「403 或 401」——两个都算过，断言本身很松。
 * **禁言不在认证层**：被禁言的用户 token 依然有效，**唯一的拦截点就是路由里的
 * `rejectIfMessageRestricted`**。也就是说这个守卫一旦被删/被绕过，没有任何别的地方兜底，
 * 而在此之前也没有任何测试会失败。
 *
 * ## 覆盖范围
 * - 上传附件（`POST /api/attachments`）——发消息的必经路径；
 * - 断言**恰好 403**（不用「403 或 401」这种或断言，否则门禁挪位置也不会被发现）；
 * - 解禁后同一请求应越过这道门禁（证明拦截来自禁言，而不是别的 403）。
 */
class MuteEnforcementRouteTest : ServerAuthzMatrixSupport() {

    private fun restrictMessages(userId: String, until: Long) {
        transaction { Users.update({ Users.id eq userId }) { it[Users.messageRestrictedUntil] = until } }
    }

    @Test
    fun `muted user is blocked from uploading attachments with exactly 403`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("bob@example.com")
        restrictMessages("u3", System.currentTimeMillis() + 3_600_000L)

        val response = client.post("/api/attachments?chatId=chat_mute_1") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.OctetStream)
            setBody(ByteArray(16) { 7 })
        }
        assertEquals(
            HttpStatusCode.Forbidden,
            response.status,
            "被禁言用户上传附件必须**恰好 403**（禁言不在认证层，路由守卫是唯一拦截点）：${response.bodyAsText()}",
        )
        assertTrue(
            response.bodyAsText().contains("限制发消息"),
            "403 应说明是「限制发消息」而不是泛化拒绝：${response.bodyAsText()}",
        )
    }

    @Test
    fun `after the restriction expires the same request clears that gate`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("bob@example.com")
        // 过期时间放在过去：`getMessageRestrictionUntil` 会把过期值归一成 0。
        restrictMessages("u3", System.currentTimeMillis() - 1_000L)

        val response = client.post("/api/attachments?chatId=chat_mute_2") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.OctetStream)
            setBody(ByteArray(16) { 7 })
        }
        // **不能只断"不是 403"**：这条请求会继续往下走，随后被"不是该聊成员"拦成另一个 403。
        // 要断的是"这一道门禁"是否放行——按文案精确定位，而不是按状态码粗判。
        val body = response.bodyAsText()
        assertTrue(
            !body.contains("限制发消息"),
            "禁言过期后不得再被发消息门禁拦下（若仍提示限制发消息，说明过期判定写错）：$body",
        )
    }
}
