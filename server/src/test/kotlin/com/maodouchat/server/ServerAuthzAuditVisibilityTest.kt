package com.maodouchat.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 矩阵 7：/audit 审计日志可见性。
 *
 * 期望：群主/管理员可读；普通成员、非成员、被封禁账号不可读。
 */
class ServerAuthzAuditVisibilityTest : ServerAuthzMatrixSupport() {

    @Test
    fun `group audit log is visible to owner and admin only`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), creatorId = "u1", name = "Audit Visibility")
        client.promoteToAdmin(owner, chatId, "u4")

        val renamed = client.putJson("/api/chats/$chatId/name", owner, """{"groupName":"Audit Visibility 2"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())

        val ownerRead = client.getAuth("/api/chats/$chatId/audit", owner)
        assertEquals(HttpStatusCode.OK, ownerRead.status, ownerRead.bodyAsText())

        val adminRead = client.getAuth("/api/chats/$chatId/audit", admin)
        assertEquals(HttpStatusCode.OK, adminRead.status, adminRead.bodyAsText())

        val memberRead = client.getAuth("/api/chats/$chatId/audit", member)
        assertEquals(
            HttpStatusCode.Forbidden,
            memberRead.status,
            "普通成员不应读取管理员审计日志: ${memberRead.bodyAsText()}",
        )

        val outsiderRead = client.getAuth("/api/chats/$chatId/audit", outsider)
        assertEquals(HttpStatusCode.Forbidden, outsiderRead.status, outsiderRead.bodyAsText())

        val anonRead = client.get("/api/chats/$chatId/audit")
        assertEquals(HttpStatusCode.Unauthorized, anonRead.status, anonRead.bodyAsText())
    }
}
