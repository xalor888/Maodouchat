package com.maodouchat.server

import com.maodouchat.server.repository.ConversationCreationRepository
import com.maodouchat.server.repository.create
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 每群独立成员上限：owner/admin 权限、范围校验、邀请与 token 入群封顶。 */
class GroupMemberLimitRouteTest : GroupAdminRouteTestSupport() {

    @Test
    fun `member limit endpoint enforces owner admin and range then caps invites`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val third = client.login("bob@example.com")
        val fourth = client.login("elena@example.com")
        val fifth = client.login("sarah@example.com")
        val chatId = seedGroup(listOf("u1", "u2"), name = "Limit Group")

        val initial = client.get("/api/chats/$chatId") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals(HttpStatusCode.OK, initial.status, initial.bodyAsText())
        val initialBody = bodyJson(initial.bodyAsText())
        assertTrue(initialBody.containsKey("memberLimit"), "未设置时也必须显式返回 memberLimit")
        assertEquals("null", initialBody["memberLimit"]!!.jsonPrimitive.content)
        assertEquals("200", initialBody.string("memberLimitDefault"))

        val memberAttempt = client.putJson("/api/chats/$chatId/member-limit", member, """{"memberLimit":3}""")
        assertEquals(HttpStatusCode.Forbidden, memberAttempt.status)
        assertEquals("GROUP_PERMISSION_DENIED", bodyJson(memberAttempt.bodyAsText()).string("code"))

        val tooLow = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":1}""")
        assertEquals(HttpStatusCode.BadRequest, tooLow.status)
        assertEquals("GROUP_MEMBER_LIMIT_INVALID", bodyJson(tooLow.bodyAsText()).string("code"))

        val tooHigh = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":201}""")
        assertEquals(HttpStatusCode.BadRequest, tooHigh.status)
        assertEquals("GROUP_MEMBER_LIMIT_INVALID", bodyJson(tooHigh.bodyAsText()).string("code"))

        val updated = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":3}""")
        assertEquals(HttpStatusCode.OK, updated.status, updated.bodyAsText())
        assertEquals("3", bodyJson(updated.bodyAsText()).string("memberLimit"))

        val refreshed = client.get("/api/chats/$chatId") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals("3", bodyJson(refreshed.bodyAsText()).string("memberLimit"))

        val inviteThird = client.postJson("/api/chats/$chatId/members", owner, """{"participantIds":["u3"]}""")
        assertEquals(HttpStatusCode.OK, inviteThird.status, inviteThird.bodyAsText())
        client.acceptInviteFor(third, chatId)

        val inviteFourthAtLimit = client.postJson("/api/chats/$chatId/members", owner, """{"participantIds":["u4"]}""")
        assertEquals(HttpStatusCode.Conflict, inviteFourthAtLimit.status)
        assertEquals("GROUP_MEMBER_LIMIT_EXCEEDED", bodyJson(inviteFourthAtLimit.bodyAsText()).string("code"))

        val promoted = client.putJson("/api/chats/$chatId/members/u2/role", owner, """{"role":"ADMIN"}""")
        assertEquals(HttpStatusCode.OK, promoted.status, promoted.bodyAsText())
        val adminUpdate = client.putJson("/api/chats/$chatId/member-limit", member, """{"memberLimit":4}""")
        assertEquals(HttpStatusCode.OK, adminUpdate.status, adminUpdate.bodyAsText())
        assertEquals("4", bodyJson(adminUpdate.bodyAsText()).string("memberLimit"))

        val inviteFourthByAdmin = client.postJson("/api/chats/$chatId/members", member, """{"participantIds":["u4"]}""")
        assertEquals(HttpStatusCode.OK, inviteFourthByAdmin.status, inviteFourthByAdmin.bodyAsText())
        client.acceptInviteFor(fourth, chatId)

        val inviteFifth = client.postJson("/api/chats/$chatId/members", member, """{"participantIds":["u5"]}""")
        assertEquals(HttpStatusCode.Conflict, inviteFifth.status)
        assertEquals("GROUP_MEMBER_LIMIT_EXCEEDED", bodyJson(inviteFifth.bodyAsText()).string("code"))
    }

    @Test
    fun `join by invite token also respects the per group limit`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val joiner = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u1", "u2"), name = "Token Limit Group")

        val updated = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":2}""")
        assertEquals(HttpStatusCode.OK, updated.status, updated.bodyAsText())

        val invite = client.postJson(
            "/api/chats/$chatId/invite-token",
            owner,
            """{"rotate":true,"expiresInSeconds":3600,"maxUses":10}""",
        )
        assertEquals(HttpStatusCode.OK, invite.status, invite.bodyAsText())
        val token = bodyJson(invite.bodyAsText()).string("token")
        assertNotNull(token)

        val join = client.postJson("/api/chats/join-by-invite", joiner, """{"token":"$token"}""")
        assertEquals(HttpStatusCode.Conflict, join.status)
        assertEquals("GROUP_MEMBER_LIMIT_EXCEEDED", bodyJson(join.bodyAsText()).string("code"))
    }

    @Test
    fun `direct chat cannot have a member limit`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val direct = ConversationCreationRepository().create(listOf("u1", "u2"))

        val limit = client.putJson("/api/chats/${direct.id}/member-limit", owner, """{"memberLimit":3}""")
        assertEquals(HttpStatusCode.NotFound, limit.status)
        assertEquals("GROUP_NOT_FOUND", bodyJson(limit.bodyAsText()).string("code"))
    }
}
