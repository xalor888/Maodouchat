package com.maodouchat.e2e

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.SendMessageRequestV2
import com.maodouchat.crypto.SignalKeyExchange
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.domain.messaging.MessagingV2Content
import com.maodouchat.messaging.v2.MessagingV2DomainSink
import com.maodouchat.messaging.v2.SignalMessagingV2EnvelopePreparer
import com.maodouchat.messaging.v2.SignalMessagingV2EnvelopeProcessor
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.api.AuthApiClient
import com.maodouchat.network.api.ConversationApiClient
import com.maodouchat.network.api.MessagingApiClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 联系人 / 好友协议闭环（真服务端 + 真实 HTTP；仅拉黑用例额外用真实 libsignal 加密）。
 *
 * 账号与其它 E2E 类完全错开（u7/u8/u9/u10/u11/u12/u13），避免共享服务端时把别人的
 * 首设备状态踩成 PENDING。每条用例开始前把本对账号的关系重置到确定状态，测试顺序无关。
 *
 * 覆盖：
 * 1. 好友申请发送 → 双方收/发件箱 → 接受 → 双向好友列表；
 * 2. 重复申请 / 反向申请 / 加自己 / 不存在的用户 的具体错误码；拒绝后可重新申请；撤销；
 * 3. 拉黑：好友关系被清理、双方发消息都 403 CONVERSATION_BLOCKED、被拉黑方收不到；
 *    解除拉黑后消息恢复（用真实加密消息验证）；
 * 4. 举报：落库（/api/reports/mine 可查）、24h 去重、不能举报自己/不存在的用户；
 * 5. 删好友：双向失效、可重新申请并再次成为好友。
 *
 * **已知无法验证**：备注名（remark/nickname）服务端没有字段也没有端点——客户端只在 Room
 * 本地保存（见 `UserRepository.setContactRemark`），因此「备注名跨设备同步」在协议层不存在，
 * 本类不做伪造断言。
 */
@RunWith(AndroidJUnit4::class)
class ContactsHttpE2ETest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val json = Json { encodeDefaults = true }

    private class RecordingSink : MessagingV2DomainSink {
        val commits = mutableListOf<Pair<MessagingV2InboxEntity, MessagingV2Content>>()
        val bodies get() = commits.map { it.second.body }

        override suspend fun commit(envelope: MessagingV2InboxEntity, content: MessagingV2Content) {
            commits += envelope to content
        }
    }

    private class Account(val auth: AuthResponse, val protocol: SignalProtocol) {
        val token get() = auth.token
        val userId get() = auth.userId
        val deviceId get() = protocol.context.localDeviceId
    }

    private data class HttpResult(val code: Int, val body: String) {
        fun jsonObject(): kotlinx.serialization.json.JsonObject? = runCatching {
            Json.parseToJsonElement(body).jsonObject
        }.getOrNull()

        fun errorCode(): String? = jsonObject()?.get("code")?.jsonPrimitive?.content
        fun id(): String? = jsonObject()?.get("id")?.jsonPrimitive?.content
        fun status(): String? = jsonObject()?.get("status")?.jsonPrimitive?.content
    }

    private companion object {
        @Volatile private var fixtureFailure: Throwable? = null

        fun useSession(auth: AuthResponse) {
            ApiService.clearSessionTokens()
            TokenManager.getInstance(ApplicationProvider.getApplicationContext()).saveAuthSession(
                token = auth.token,
                refreshToken = auth.refreshToken,
                userId = auth.userId,
                accessTokenExpiresAt = auth.expiresAt,
                refreshTokenExpiresAt = auth.refreshExpiresAt,
            )
        }
    }

    @Before
    fun requireE2eServer() {
        val enabled = InstrumentationRegistry.getArguments().getString("e2eHttp")
        Assume.assumeTrue(
            "需要真服务端：请用 scripts/two-device-http-e2e.sh 运行（会注入 e2eHttp=1 与服务端地址）",
            enabled == "1",
        )
        fixtureFailure?.let { org.junit.Assume.assumeNoException("联系人夹具已在本次运行中失败", it) }
    }

    // ---------------------------------------------------------------- helpers

    private fun baseUrl(): String {
        val url = ApiConfig.BASE_URL
        assertTrue(
            "这个用例必须跑在注入的 E2E 服务端地址上，实际 BASE_URL=$url",
            url.contains("10.0.2.2") || url.contains("127.0.0.1") || url.contains("localhost"),
        )
        return url.trimEnd('/')
    }

    private fun call(method: String, path: String, token: String, body: String? = null): HttpResult {
        val builder = Request.Builder().url(baseUrl() + path).header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PUT" -> builder.put(body?.toRequestBody("application/json".toMediaType()) ?: ByteArray(0).toRequestBody(null))
            else -> error("unsupported $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    private fun assertError(result: HttpResult, status: Int, code: String) {
        assertEquals("HTTP 状态；body=${result.body}", status, result.code)
        assertEquals("错误码；body=${result.body}", code, result.errorCode())
    }

    private fun login(email: String, expectedUserId: String): AuthResponse = runBlocking {
        AuthApiClient.login(email, "password123", "").getOrThrow().also {
            check(it.userId == expectedUserId) { "$email 应当是 $expectedUserId，实际 ${it.userId}" }
        }
    }

    /** 首设备自确认（与群成员类相同的真实路径，不用审批旁路）。 */
    private suspend fun bootstrapFirstDevice(auth: AuthResponse): Account {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        val protocol = SignalProtocol(db.signalKeyDao(), db.identityTrustDao())
        useSession(auth)
        val ok = protocol.initialize(auth.token, auth.userId)
        val cause = protocol.lastInitializationFailure()?.let { "${it::class.java.simpleName}: ${it.message}" }
        check(ok) { "${auth.userId} 首设备 bootstrap 失败；原因=$cause" }
        val self = SignalKeyExchange.fetchDevices(auth.token, auth.userId, protocol.context.localDeviceId)
            .getOrThrow()
            .firstOrNull { it.deviceId == protocol.context.localDeviceId }
            ?: error("服务端上找不到 ${auth.userId} 刚注册的设备")
        check(self.status == "CONFIRMED") { "首设备必须自动确认，实际 ${self.status}" }
        return Account(auth, protocol)
    }

    private fun friendIds(auth: AuthResponse): Set<String> {
        val result = call("GET", "/api/friends", auth.token)
        assertEquals("好友列表必须 200；body=${result.body}", 200, result.code)
        return runCatching {
            Json.parseToJsonElement(result.body).jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet()
        }.getOrThrow()
    }

    private fun pendingOutgoing(auth: AuthResponse): List<Pair<String, String>> {
        val result = call("GET", "/api/friends/requests/outgoing?status=PENDING&limit=100", auth.token)
        assertEquals("发件箱必须 200；body=${result.body}", 200, result.code)
        return runCatching {
            Json.parseToJsonElement(result.body).jsonArray.map {
                val obj = it.jsonObject
                obj["id"]!!.jsonPrimitive.content to
                    obj["toUser"]!!.jsonObject["id"]!!.jsonPrimitive.content
            }
        }.getOrThrow()
    }

    private fun sendFriendRequest(from: AuthResponse, toUserId: String, message: String = "e2e"): HttpResult =
        call(
            "POST",
            "/api/friends/requests",
            from.token,
            """{"toUserId":"$toUserId","message":"$message"}""",
        )

    /** 把一对账号恢复到「非好友、无待处理申请、双向未拉黑」。 */
    private fun resetRelationship(a: AuthResponse, b: AuthResponse) {
        call("DELETE", "/api/users/block/${b.userId}", a.token)
        call("DELETE", "/api/users/block/${a.userId}", b.token)
        listOf(a, b).forEach { requester ->
            val target = if (requester.userId == a.userId) b.userId else a.userId
            pendingOutgoing(requester)
                .filter { it.second == target }
                .forEach { (id, _) -> call("POST", "/api/friends/requests/$id/cancel", requester.token) }
        }
        call("DELETE", "/api/friends/${b.userId}", a.token)
        call("DELETE", "/api/friends/${a.userId}", b.token)
        assertTrue("重置后 ${a.userId} 不应有 ${b.userId} 好友", b.userId !in friendIds(a))
        assertTrue("重置后 ${b.userId} 不应有 ${a.userId} 好友", a.userId !in friendIds(b))
    }

    private fun makeFriends(a: AuthResponse, b: AuthResponse) {
        val created = sendFriendRequest(a, b.userId)
        assertEquals("好友申请必须 201；body=${created.body}", 201, created.code)
        val requestId = created.id() ?: error("申请响应缺少 id：${created.body}")
        val accepted = call("POST", "/api/friends/requests/$requestId/accept", b.token)
        assertEquals("接受申请必须 200；body=${accepted.body}", 200, accepted.code)
        assertEquals("ACCEPTED", accepted.status())
        assertTrue("A 的好友列表必须有 B", b.userId in friendIds(a))
        assertTrue("B 的好友列表必须有 A", a.userId in friendIds(b))
    }

    private fun directChat(a: AuthResponse, otherUserId: String): ChatDto {
        useSession(a)
        return runBlocking {
            ConversationApiClient.createChat(a.token, participantIds = listOf(otherUserId), isGroup = false).getOrThrow()
        }
    }

    private fun encryptedDirectEnvelope(
        sender: Account,
        conversationId: String,
        bodyText: String,
    ): SendMessageRequestV2 {
        useSession(sender.auth)
        val snapshot = runBlocking {
            MessagingApiClient.getConversationSnapshotV2(sender.token, conversationId).getOrThrow()
        }
        val contentJson = json.encodeToString(
            MessagingV2Content.serializer(),
            MessagingV2Content(version = 2, type = "TEXT", body = bodyText),
        )
        val encrypted = runBlocking {
            sender.protocol.encryptMultiRecipientContentEnvelopeWithTargets(
                token = sender.token,
                recipientIds = snapshot.targets.map { it.userId }.distinct(),
                plaintext = contentJson,
                payloadType = "TEXT",
                includeCurrentUserDevices = true,
                requiredRecipientIds = snapshot.targets.map { it.userId }
                    .filterNot { it == sender.userId }.toSet(),
            ).getOrThrow()
        }
        val preparer = SignalMessagingV2EnvelopePreparer(
            signalProtocol = sender.protocol,
            snapshotProvider = { _, _ -> error("E2E 不使用 snapshotProvider") },
        )
        return SendMessageRequestV2(
            id = "contact-${UUID.randomUUID()}",
            conversationId = conversationId,
            kind = "DATA",
            clientTimestamp = System.currentTimeMillis(),
            groupRevision = snapshot.memberRevision,
            attachmentIds = emptyList(),
            envelopes = encrypted.ciphertexts.map {
                EncryptedDeviceEnvelopeRequestV2(
                    recipientUserId = it.userId,
                    recipientDeviceId = it.deviceId,
                    ciphertextType = preparer.wireCiphertextType(it.ciphertextType),
                    ciphertext = it.ciphertext,
                )
            },
        )
    }

    private fun send(auth: AuthResponse, request: SendMessageRequestV2): HttpResult =
        call("POST", "/api/v2/messages", auth.token, json.encodeToString(SendMessageRequestV2.serializer(), request))

    private fun pendingMessageIds(auth: AuthResponse): Set<String> {
        useSession(auth)
        return runBlocking {
            MessagingApiClient.getPendingInboxV2(auth.token, 500).getOrThrow().envelopes
        }.map { it.messageId }.toSet()
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun aFriendRequestIsDeliveredListedAndAcceptedIntoBothFriendLists() {
        val a = login("zhangsan@example.com", "u7")
        val b = login("lisi@example.com", "u8")
        resetRelationship(a, b)

        val created = sendFriendRequest(a, b.userId, "你好，我是张三")
        assertEquals("好友申请必须 201；body=${created.body}", 201, created.code)
        val requestId = created.id() ?: error("申请响应缺少 id：${created.body}")
        assertEquals("PENDING", created.status())
        assertEquals("申请人必须是 A", a.userId, created.jsonObject()!!["fromUser"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("被申请人必须是 B", b.userId, created.jsonObject()!!["toUser"]!!.jsonObject["id"]!!.jsonPrimitive.content)

        // 收件箱 / 发件箱都能看到这条 PENDING。
        val incoming = call("GET", "/api/friends/requests/incoming?status=PENDING&limit=100", b.token)
        assertEquals(200, incoming.code)
        assertTrue(
            "B 的收件箱必须有这条申请；body=${incoming.body}",
            incoming.body.contains(requestId),
        )
        val outgoing = call("GET", "/api/friends/requests/outgoing?status=PENDING&limit=100", a.token)
        assertEquals(200, outgoing.code)
        assertTrue("A 的发件箱必须有这条申请；body=${outgoing.body}", outgoing.body.contains(requestId))

        val accepted = call("POST", "/api/friends/requests/$requestId/accept", b.token)
        assertEquals("接受申请必须 200；body=${accepted.body}", 200, accepted.code)
        assertEquals("ACCEPTED", accepted.status())
        assertEquals("好友列表必须双向可见", setOf(b.userId), friendIds(a))
        assertEquals("好友列表必须双向可见", setOf(a.userId), friendIds(b))

        // 已是好友时再发申请 → 409 ALREADY_FRIENDS。
        assertError(sendFriendRequest(a, b.userId), 409, "ALREADY_FRIENDS")
    }

    @Test
    fun duplicateSelfAndCrossFriendRequestsAreRejectedWithSpecificCodes() {
        val a = login("wangwu@example.com", "u9")
        val b = login("david@example.com", "u10")
        resetRelationship(a, b)

        val first = sendFriendRequest(a, b.userId)
        assertEquals(201, first.code)
        // 同一方向重复申请。
        assertError(sendFriendRequest(a, b.userId), 409, "ALREADY_PENDING")
        // 反向申请：提示对方已向我发起申请，而不是再建一条。
        assertError(sendFriendRequest(b, a.userId), 409, "INCOMING_PENDING")
        // 加自己。
        assertError(sendFriendRequest(a, a.userId), 403, "SELF")
        // 不存在的用户。
        assertError(sendFriendRequest(a, "u999"), 404, "USER_NOT_FOUND")

        // B 拒绝后，A 可以重新申请（拒绝不是永久拉黑）。
        val requestId = first.id()!!
        val rejected = call("POST", "/api/friends/requests/$requestId/reject", b.token)
        assertEquals("拒绝申请必须 200；body=${rejected.body}", 200, rejected.code)
        assertEquals("REJECTED", rejected.status())
        val again = sendFriendRequest(a, b.userId)
        assertEquals("被拒后必须能重新申请；body=${again.body}", 201, again.code)

        // 申请人撤销。
        val cancelled = call("POST", "/api/friends/requests/${again.id()!!}/cancel", a.token)
        assertEquals("撤销申请必须 200；body=${cancelled.body}", 200, cancelled.code)
        assertEquals("CANCELLED", cancelled.status())
        assertEquals("撤销后不应残留待处理申请", 0, pendingOutgoing(a).count { it.second == b.userId })
    }

    @Test
    fun blockingAPeerRemovesFriendshipAndRejectsMessagesBothWaysUntilUnblocked() {
        val a = runBlocking { bootstrapFirstDevice(login("emma@example.com", "u11")) }
        val b = runBlocking { bootstrapFirstDevice(login("zhaoliu@example.com", "u12")) }
        resetRelationship(a.auth, b.auth)
        makeFriends(a.auth, b.auth)

        val chat = directChat(a.auth, b.userId)
        // 拉黑前先真实加密一条，模拟「消息已写好、但发送时对方已被拉黑」。
        val blockedMessage = encryptedDirectEnvelope(a, chat.id, "must-not-arrive")

        val blocked = call("POST", "/api/users/block/${b.userId}", a.token)
        assertEquals("拉黑必须 200；body=${blocked.body}", 200, blocked.code)
        val blocks = call("GET", "/api/users/blocks", a.token)
        assertTrue("拉黑列表必须包含 B；body=${blocks.body}", blocks.body.contains(b.userId))
        val details = call("GET", "/api/users/blocks/details", a.token)
        assertTrue("拉黑详情必须包含 B；body=${details.body}", details.body.contains(b.userId))

        // 拉黑会清理好友关系（服务端 BlockService 的真实语义），双方列表都不再互见。
        assertFalse("拉黑后 A 的好友列表不应再有 B", b.userId in friendIds(a.auth))
        assertFalse("拉黑后 B 的好友列表不应再有 A", a.userId in friendIds(b.auth))

        // A 发送已加密的消息 → 403 CONVERSATION_BLOCKED，且 B 收件箱里没有它。
        assertError(send(a.auth, blockedMessage), 403, "CONVERSATION_BLOCKED")
        assertFalse(
            "被拦截的消息不得出现在 B 的收件箱",
            blockedMessage.id in pendingMessageIds(b.auth),
        )

        // 反向同样被拦（拉黑是双向生效的会话封闭）。
        val reverse = SendMessageRequestV2(
            id = "contact-reverse-${UUID.randomUUID()}",
            conversationId = chat.id,
            kind = "DATA",
            clientTimestamp = System.currentTimeMillis(),
            groupRevision = null,
            attachmentIds = emptyList(),
            envelopes = emptyList(),
        )
        assertError(send(b.auth, reverse), 403, "CONVERSATION_BLOCKED")

        // 拉黑期间好友申请也被拒。
        assertError(sendFriendRequest(a.auth, b.userId), 403, "BLOCKED")
        assertError(sendFriendRequest(b.auth, a.userId), 403, "BLOCKED")

        // 解除拉黑：消息恢复；但好友关系不会自动恢复（必须重新申请）。
        val unblocked = call("DELETE", "/api/users/block/${b.userId}", a.token)
        assertEquals("解除拉黑必须 200；body=${unblocked.body}", 200, unblocked.code)
        val blocksAfter = call("GET", "/api/users/blocks", a.token)
        assertFalse("解除拉黑后拉黑列表不应再有 B；body=${blocksAfter.body}", blocksAfter.body.contains(b.userId))
        assertFalse("解除拉黑不会自动恢复好友关系", b.userId in friendIds(a.auth))

        val restored = encryptedDirectEnvelope(a, chat.id, "after-unblock")
        val sent = send(a.auth, restored)
        assertEquals("解除拉黑后必须能发送；body=${sent.body}", 202, sent.code)

        // B 用生产 processor 解开这条消息，证明整条链路恢复。
        useSession(b.auth)
        val rows = runBlocking {
            MessagingApiClient.getPendingInboxV2(b.token, 500).getOrThrow().envelopes
        }.filter { it.conversationId == chat.id }.sortedBy { it.sequence }
        val sink = RecordingSink()
        val processor = SignalMessagingV2EnvelopeProcessor(
            signalProtocol = b.protocol,
            domainSink = sink,
            groupRevisionProvider = { null },
            onSenderKeyMissing = { _, _ -> },
            inboxDao = null,
        )
        runBlocking {
            rows.forEach {
                processor.process(
                    MessagingV2InboxEntity(
                        envelopeId = it.envelopeId,
                        ownerUserId = b.userId,
                        deviceId = b.deviceId,
                        sequence = it.sequence,
                        messageId = it.messageId,
                        conversationId = it.conversationId,
                        senderUserId = it.senderUserId,
                        senderDeviceId = it.senderDeviceId,
                        kind = it.kind,
                        groupRevision = it.groupRevision,
                        clientTimestamp = it.clientTimestamp,
                        serverTimestamp = it.serverTimestamp,
                        ciphertextType = it.ciphertextType,
                        ciphertext = it.ciphertext,
                    ),
                )
            }
        }
        assertTrue("B 必须解出解除拉黑后的消息", sink.bodies.contains("after-unblock"))
    }

    @Test
    fun reportingAPeerIsPersistedAndDeduplicatedButSelfAndUnknownTargetsAreRejected() {
        val reporter = login("sunqi@example.com", "u13")
        val target = login("zhangsan@example.com", "u7")

        val reportBody = """{"targetType":"USER","targetId":"${target.userId}","reason":"SPAM","description":"e2e report"}"""
        val created = call("POST", "/api/reports", reporter.token, reportBody)
        assertEquals("举报必须 201；body=${created.body}", 201, created.code)
        val reportId = created.id() ?: error("举报响应缺少 id：${created.body}")
        assertEquals("OPEN", created.status())
        assertEquals(reporter.userId, created.jsonObject()!!["reporterId"]!!.jsonPrimitive.content)
        assertEquals(target.userId, created.jsonObject()!!["targetId"]!!.jsonPrimitive.content)

        // 落库可查：/api/reports/mine 是举报持久化的读路径。
        val mine = call("GET", "/api/reports/mine", reporter.token)
        assertEquals(200, mine.code)
        assertTrue("我的举报必须能查到刚落库的那条；body=${mine.body}", mine.body.contains(reportId))

        // 24h 内同目标重复举报 → 返回同一条（幂等去重），不产生第二条。
        val duplicate = call("POST", "/api/reports", reporter.token, reportBody)
        assertEquals("重复举报也必须 201；body=${duplicate.body}", 201, duplicate.code)
        assertEquals("重复举报必须命中同一条记录", reportId, duplicate.id())
        val mineAfter = call("GET", "/api/reports/mine", reporter.token)
        val occurrences = mineAfter.body.split(reportId).size - 1
        assertEquals("去重后只应存在一条该 id 的举报", 1, occurrences)

        // 不能举报自己 / 不存在的用户（这两个分支只回 error 文本，没有 code 字段）。
        val selfReport = call("POST", "/api/reports", reporter.token, """{"targetType":"USER","targetId":"${reporter.userId}","reason":"SPAM"}""")
        assertEquals(400, selfReport.code)
        assertTrue("拒绝原因应为「不能举报自己」；body=${selfReport.body}", selfReport.body.contains("不能举报自己"))

        val missing = call("POST", "/api/reports", reporter.token, """{"targetType":"USER","targetId":"u999","reason":"SPAM"}""")
        assertEquals(400, missing.code)
        assertTrue("拒绝原因应为「用户不存在」；body=${missing.body}", missing.body.contains("用户不存在"))
    }

    @Test
    fun unfriendingIsBidirectionalAndAllowsAFreshFriendRequest() {
        val a = login("zhangsan@example.com", "u7")
        val b = login("lisi@example.com", "u8")
        resetRelationship(a, b)
        makeFriends(a, b)

        val removed = call("DELETE", "/api/friends/${b.userId}", a.token)
        assertEquals("删好友必须 200；body=${removed.body}", 200, removed.code)
        assertFalse("删好友后 A 侧不应再有 B", b.userId in friendIds(a))
        assertFalse("删好友后 B 侧不应再有 A", a.userId in friendIds(b))
        assertError(call("DELETE", "/api/friends/${b.userId}", a.token), 404, "NOT_FRIENDS")

        // 删好友后可重新申请并被接受。
        val again = sendFriendRequest(a, b.userId)
        assertEquals("删好友后必须能重新申请；body=${again.body}", 201, again.code)
        val accepted = call("POST", "/api/friends/requests/${again.id()!!}/accept", b.token)
        assertEquals(200, accepted.code)
        assertEquals("重新接受后双向好友关系恢复", setOf(b.userId), friendIds(a))
    }
}
