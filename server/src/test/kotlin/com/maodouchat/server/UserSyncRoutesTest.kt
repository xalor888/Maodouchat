package com.maodouchat.server

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.repository.GROUP_EVENT_SCOPE_USER_ID
import com.maodouchat.server.repository.UserEventKind
import com.maodouchat.server.repository.UserEventPayloadRef
import com.maodouchat.server.repository.UserSyncRepository
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserSyncRoutesTest : ServerAuthzMatrixSupport() {

    private fun bindDevice(userId: String, deviceId: Int = 1) {
        transaction {
            SignalDevices.insert {
                it[SignalDevices.userId] = userId
                it[SignalDevices.deviceId] = deviceId
                it[deviceName] = "$userId-$deviceId"
                it[status] = "CONFIRMED"
                it[confirmedAt] = 1L
                it[confirmedByDeviceId] = deviceId
                it[createdAt] = 1L
                it[lastSeenAt] = 1L
            }
            AuthSessions.update({ AuthSessions.userId eq userId }) {
                it[AuthSessions.signalDeviceId] = deviceId
            }
        }
    }

    private fun seedGroup(chatId: String, memberIds: List<String>, joinedAtMs: Long = 0L) {
        transaction {
            Chats.insert {
                it[id] = chatId
                it[isGroup] = true
                it[memberRevision] = 1L
                it[chatType] = "GROUP"
            }
            memberIds.forEach { memberId ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[userId] = memberId
                    it[role] = "MEMBER"
                    it[joinedAt] = joinedAtMs
                }
            }
        }
    }

    @Test
    fun `unauthenticated sync endpoints return 401`() = testApplication {
        application { moduleUnderTest() }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v2/sync").status)
        assertEquals(HttpStatusCode.Unauthorized, client.postJson("/api/v2/sync/ack", "", """{"pts":1}""").status)
    }

    @Test
    fun `authenticated user without bound device receives 409 DEVICE_NOT_READY`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("alex@example.com")
        val getResp = client.getAuth("/api/v2/sync", token)
        assertEquals(HttpStatusCode.Conflict, getResp.status, getResp.bodyAsText())
        assertEquals("DEVICE_NOT_READY", bodyJson(getResp.bodyAsText()).string("code"))

        val ackResp = client.postJson("/api/v2/sync/ack", token, """{"pts":1}""")
        assertEquals(HttpStatusCode.Conflict, ackResp.status, ackResp.bodyAsText())
        assertEquals("DEVICE_NOT_READY", bodyJson(ackResp.bodyAsText()).string("code"))
    }

    @Test
    fun `sync returns events, ack advances cursor monotonically, and subsequent pull is incremental`() = testApplication {
        application { moduleUnderTest() }
        val alexToken = client.login("alex@example.com")
        val bobToken = client.login("bob@example.com")
        bindDevice("u1", deviceId = 1)
        bindDevice("u3", deviceId = 1)

        val syncRepo = UserSyncRepository()
        seedGroup("grp_sync_1", listOf("u1", "u2"))
        val p1 = syncRepo.recordEvent("u1", UserEventKind.MESSAGE, "dm_1", "msg_1", nowMs = 100L)
        val p2 = syncRepo.recordEvent(GROUP_EVENT_SCOPE_USER_ID, UserEventKind.GROUP_MESSAGE, "grp_sync_1", "msg_2", nowMs = 200L)

        // 初次拉取返回 2 条事件 + nextPts
        val firstResp = client.get("/api/v2/sync?since=0&limit=10") {
            header(HttpHeaders.Authorization, bearer(alexToken))
        }
        assertEquals(HttpStatusCode.OK, firstResp.status, firstResp.bodyAsText())
        val firstBody = bodyJson(firstResp.bodyAsText())
        val firstEvents = firstBody["events"]!!.jsonArray
        assertEquals(2, firstEvents.size)
        assertEquals(p1, firstEvents[0].jsonObject["pts"]!!.jsonPrimitive.long)
        assertEquals(p2, firstEvents[1].jsonObject["pts"]!!.jsonPrimitive.long)
        assertEquals(p2, firstBody["nextPts"]!!.jsonPrimitive.long)
        assertFalse(firstBody["hasMore"]!!.jsonPrimitive.boolean)

        // 非成员 u3 不可见 u1 的私聊或 grp_sync_1 的群事件
        val bobResp = client.getAuth("/api/v2/sync?since=0&limit=10", bobToken)
        assertEquals(HttpStatusCode.OK, bobResp.status, bobResp.bodyAsText())
        assertEquals(0, bodyJson(bobResp.bodyAsText())["events"]!!.jsonArray.size)
        assertEquals(0L, bodyJson(bobResp.bodyAsText())["nextPts"]!!.jsonPrimitive.long)

        // ACK 推进游标到 p2
        val ackResp = client.postJson("/api/v2/sync/ack", alexToken, """{"pts":$p2}""")
        assertEquals(HttpStatusCode.OK, ackResp.status, ackResp.bodyAsText())
        assertEquals(p2, bodyJson(ackResp.bodyAsText())["pts"]!!.jsonPrimitive.long)

        // ACK 单调：传更小值不回退
        val smallerAckResp = client.postJson("/api/v2/sync/ack", alexToken, """{"pts":$p1}""")
        assertEquals(HttpStatusCode.OK, smallerAckResp.status, smallerAckResp.bodyAsText())
        assertEquals(p2, bodyJson(smallerAckResp.bodyAsText())["pts"]!!.jsonPrimitive.long)

        // 新增第 3 条事件后，不带 since 的 GET 仅返回增量 p3
        val p3 = syncRepo.recordEvent("u1", UserEventKind.MESSAGE, "dm_1", "msg_3", nowMs = 300L)
        val incResp = client.getAuth("/api/v2/sync", alexToken)
        assertEquals(HttpStatusCode.OK, incResp.status, incResp.bodyAsText())
        val incBody = bodyJson(incResp.bodyAsText())
        val incEvents = incBody["events"]!!.jsonArray
        assertEquals(1, incEvents.size)
        assertEquals(p3, incEvents[0].jsonObject["pts"]!!.jsonPrimitive.long)
        assertEquals("msg_3", incEvents[0].jsonObject["payloadRef"]!!.jsonPrimitive.content)
        assertEquals(p3, incBody["nextPts"]!!.jsonPrimitive.long)
        assertTrue(!incBody["hasMore"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `sync serves group sentinel CONVERSATION to members only and isolates PRESENCE per user`() = testApplication {
        application { moduleUnderTest() }
        val alexToken = client.login("alex@example.com")
        val bobToken = client.login("bob@example.com")
        bindDevice("u1", deviceId = 1)
        bindDevice("u3", deviceId = 1)

        val syncRepo = UserSyncRepository()
        seedGroup("grp_sync_conv", listOf("u1", "u2"))
        val pConv = syncRepo.recordEvent(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.CONVERSATION,
            conversationId = "grp_sync_conv",
            payloadRef = UserEventPayloadRef.MEMBERSHIP_CHANGED,
            nowMs = 100L,
        )
        val pPresence = syncRepo.recordEvent(
            userId = "u1",
            kind = UserEventKind.PRESENCE,
            conversationId = null,
            payloadRef = UserEventPayloadRef.PRESENCE,
            nowMs = 200L,
        )

        // 群成员 u1 可见两条事件
        val alexResp = client.getAuth("/api/v2/sync?since=0&limit=10", alexToken)
        assertEquals(HttpStatusCode.OK, alexResp.status, alexResp.bodyAsText())
        val alexEvents = bodyJson(alexResp.bodyAsText())["events"]!!.jsonArray
        assertEquals(listOf(pConv, pPresence), alexEvents.map { it.jsonObject["pts"]!!.jsonPrimitive.long })
        assertEquals(UserEventKind.CONVERSATION, alexEvents[0].jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals(UserEventPayloadRef.MEMBERSHIP_CHANGED, alexEvents[0].jsonObject["payloadRef"]!!.jsonPrimitive.content)
        assertEquals(UserEventKind.PRESENCE, alexEvents[1].jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals(UserEventPayloadRef.PRESENCE, alexEvents[1].jsonObject["payloadRef"]!!.jsonPrimitive.content)

        // conversationId 过滤只返回群会话事件，不包含 conversationId == null 的 PRESENCE
        val filteredResp = client.getAuth("/api/v2/sync?since=0&limit=10&conversationId=grp_sync_conv", alexToken)
        assertEquals(HttpStatusCode.OK, filteredResp.status, filteredResp.bodyAsText())
        val filteredEvents = bodyJson(filteredResp.bodyAsText())["events"]!!.jsonArray
        assertEquals(listOf(pConv), filteredEvents.map { it.jsonObject["pts"]!!.jsonPrimitive.long })

        // 非成员 u3 不可见群哨兵 CONVERSATION 或 u1 的 PRESENCE
        val bobResp = client.getAuth("/api/v2/sync?since=0&limit=10", bobToken)
        assertEquals(HttpStatusCode.OK, bobResp.status, bobResp.bodyAsText())
        assertEquals(0, bodyJson(bobResp.bodyAsText())["events"]!!.jsonArray.size)
    }

    @Test
    fun `invalid sync query and ack parameters return 400`() = testApplication {
        application { moduleUnderTest() }
        val token = client.login("alex@example.com")
        bindDevice("u1", deviceId = 1)

        // 不只断状态码，也钉住 `code`——它是**对外契约**：客户端/脚本靠它区分"游标越界"与"参数畸形"，
        // 而这些 code 此前一个测试都没引用过（错误码覆盖棘轮把它们列在基线里）。
        suspend fun assertCode(path: String, expected: String) {
            val response = client.getAuth(path, token)
            assertEquals(HttpStatusCode.BadRequest, response.status, "$path 应 400：${response.bodyAsText()}")
            assertTrue(response.bodyAsText().contains(expected), "$path 应带 code=$expected：${response.bodyAsText()}")
        }
        assertCode("/api/v2/sync?since=-1", "INVALID_SYNC_CURSOR")
        assertCode("/api/v2/sync?since=notanumber", "INVALID_SYNC_CURSOR")
        assertCode("/api/v2/sync?conversationId=bad/id", "INVALID_CONVERSATION_ID")

        listOf("""{"pts":-5}""", "{}").forEach { body ->
            val response = client.postJson("/api/v2/sync/ack", token, body)
            assertEquals(HttpStatusCode.BadRequest, response.status, "ack $body 应 400：${response.bodyAsText()}")
            assertTrue(
                response.bodyAsText().contains("INVALID_SYNC_ACK"),
                "ack $body 应带 code=INVALID_SYNC_ACK：${response.bodyAsText()}",
            )
        }
    }
}
