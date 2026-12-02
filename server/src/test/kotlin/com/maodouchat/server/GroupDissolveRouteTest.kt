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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** 群主解散群聊：owner-only + 二次确认 + 级联删除后全员不可见。 */
class GroupDissolveRouteTest : GroupAdminRouteTestSupport() {

    @Test
    fun `owner can dissolve a group with members and everyone loses access`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u1", "u2"), name = "Dissolve Me")

        val missingConfirm = client.post("/api/chats/$chatId/dissolve") {
            header(HttpHeaders.Authorization, bearer(owner))
        }
        assertEquals(HttpStatusCode.BadRequest, missingConfirm.status)
        assertEquals("GROUP_DISSOLVE_CONFIRMATION_REQUIRED", bodyJson(missingConfirm.bodyAsText()).string("code"))

        val falseConfirm = client.postJson("/api/chats/$chatId/dissolve", owner, """{"confirm":false}""")
        assertEquals(HttpStatusCode.BadRequest, falseConfirm.status)
        assertEquals("GROUP_DISSOLVE_CONFIRMATION_REQUIRED", bodyJson(falseConfirm.bodyAsText()).string("code"))

        val memberAttempt = client.postJson("/api/chats/$chatId/dissolve", member, """{"confirm":true}""")
        assertEquals(HttpStatusCode.Forbidden, memberAttempt.status)
        assertEquals("GROUP_PERMISSION_DENIED", bodyJson(memberAttempt.bodyAsText()).string("code"))

        val outsiderAttempt = client.postJson("/api/chats/$chatId/dissolve", outsider, """{"confirm":true}""")
        assertEquals(HttpStatusCode.Forbidden, outsiderAttempt.status)
        assertEquals("GROUP_ACTOR_NOT_MEMBER", bodyJson(outsiderAttempt.bodyAsText()).string("code"))

        val dissolved = client.postJson("/api/chats/$chatId/dissolve", owner, """{"confirm":true}""")
        assertEquals(HttpStatusCode.OK, dissolved.status, dissolved.bodyAsText())
        assertEquals("dissolved", bodyJson(dissolved.bodyAsText()).string("status"))

        val ownerGet = client.get("/api/chats/$chatId") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals(HttpStatusCode.NotFound, ownerGet.status)
        val memberGet = client.get("/api/chats/$chatId") { header(HttpHeaders.Authorization, bearer(member)) }
        assertEquals(HttpStatusCode.NotFound, memberGet.status)

        val ownerList = client.get("/api/chats") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals(HttpStatusCode.OK, ownerList.status)
        val listedIds = json.parseToJsonElement(ownerList.bodyAsText()).jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertFalse(chatId in listedIds, "解散后会话列表不得再出现该群")

        val memberList = client.get("/api/chats") { header(HttpHeaders.Authorization, bearer(member)) }
        assertEquals(HttpStatusCode.OK, memberList.status)
        val memberListedIds = json.parseToJsonElement(memberList.bodyAsText()).jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertFalse(chatId in memberListedIds, "解散后成员会话列表也不得再出现该群")
    }

    @Test
    fun `dissolve keeps other groups intact`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val keepId = seedGroup(listOf("u1", "u2"), name = "Keep Me")
        val dropId = seedGroup(listOf("u1", "u2"), name = "Drop Me")

        val dissolved = client.postJson("/api/chats/$dropId/dissolve", owner, """{"confirm":true}""")
        assertEquals(HttpStatusCode.OK, dissolved.status, dissolved.bodyAsText())

        val kept = client.get("/api/chats/$keepId") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals(HttpStatusCode.OK, kept.status)
        assertEquals("Keep Me", bodyJson(kept.bodyAsText()).string("groupName"))
        val dropped = client.get("/api/chats/$dropId") { header(HttpHeaders.Authorization, bearer(owner)) }
        assertEquals(HttpStatusCode.NotFound, dropped.status)
    }

    @Test
    fun `direct chat cannot be dissolved`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val direct = ConversationCreationRepository().create(listOf("u1", "u2"))

        val dissolve = client.postJson("/api/chats/${direct.id}/dissolve", owner, """{"confirm":true}""")
        assertEquals(HttpStatusCode.NotFound, dissolve.status)
        assertEquals("GROUP_NOT_FOUND", bodyJson(dissolve.bodyAsText()).string("code"))
    }
}
