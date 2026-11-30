package com.maodouchat.e2e

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.SignalMessageDto
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.network.api.AuthApiClient
import com.maodouchat.network.api.ConversationApiClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 通话信令协议闭环（真服务端 + 真实 HTTP + 真实 [com.maodouchat.network.api.CallSignalingApiClient]）。
 *
 * 只验证**信令面**，不碰 WebRTC 媒体：服务端在通话里只做三件事——校验/顺序准入、把信令按
 * (epoch, sequence, timestamp, id) 排好队、由接收端 `GET /api/signaling/pending` 一次性取走
 * 并删除。没有服务端通话状态机、没有服务端超时执行器：超时是客户端计时后自己发 `hang-up`。
 * 本类用真实调用路径把这几条语义钉住。
 *
 * 覆盖：
 * 1. offer → 被叫 pending 收到 → answer → 主叫 pending 收到 → hang-up → 被叫收到终端信令；
 *    ICE 配置下发（STUN 必有；TURN 视部署配置，若开启则凭证必须完整）；
 * 2. 拒接：被叫发 `reject`，主叫收到且 callId/fromUserId 正确；
 * 3. 超时（客户端计时路径）：主叫在对方拉取前发 hang-up，旧 offer 被清掉，冷启动
 *    `offersOnly=true` 只拿到终端信令，不会弹幽灵来电；
 * 4. 重复挂断 / 幂等键重放：同一个 call 只留一条终端信令；
 * 5. epoch/sequence 准入：落后的信令 409 CALL_SIGNAL_STALE，下一 epoch 恢复投递且按序返回；
 * 6. 准入错误码：给自己发、目标不存在、非法类型（大小写敏感）、非法 callId、无共同会话、被拉黑。
 *
 * 与其它 E2E 类共用种子账号（u1 alex / u2 alice），但本类**不注册 Signal 设备**，
 * 只登录 + 建一条 1:1 会话，因此不会把任何账号的首设备状态踩成 PENDING。
 */
@RunWith(AndroidJUnit4::class)
class CallSignalingHttpE2ETest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private class HttpResult(val code: Int, val body: String) {
        fun jsonObject(): kotlinx.serialization.json.JsonObject? = runCatching {
            Json.parseToJsonElement(body).jsonObject
        }.getOrNull()

        fun errorCode(): String? = jsonObject()?.get("code")?.jsonPrimitive?.content
    }

    private data class Creds(val token: String, val userId: String)

    private companion object {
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

    private fun call(method: String, path: String, token: String?, body: String? = null): HttpResult {
        val builder = Request.Builder().url(baseUrl() + path)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            else -> error("unsupported $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    private fun assertError(result: HttpResult, status: Int, message: String) {
        assertEquals("HTTP 状态；body=${result.body}", status, result.code)
        assertEquals(
            "错误文案；body=${result.body}",
            message,
            result.jsonObject()?.get("error")?.jsonPrimitive?.content,
        )
    }

    private fun login(email: String, expectedUserId: String): AuthResponse = runBlocking {
        AuthApiClient.login(email, "password123", "").getOrThrow().also {
            check(it.userId == expectedUserId) { "$email 应当是 $expectedUserId，实际 ${it.userId}" }
        }
    }

    private fun newCallId(): String = "e2e-" + UUID.randomUUID().toString().replace("-", "").take(12)

    /** 本类只用一条 1:1 会话（信令的准入要求双方有共同会话），按需创建一次。 */
    private var directChatId: String? = null

    private fun ensureDirectChat(a: AuthResponse, b: AuthResponse): String {
        directChatId?.let { return it }
        useSession(a)
        val chat = runBlocking {
            ConversationApiClient.createChat(a.token, participantIds = listOf(b.userId), isGroup = false).getOrThrow()
        }
        check(chat.id.isNotBlank()) { "1:1 会话创建失败：$chat" }
        directChatId = chat.id
        return chat.id
    }

    /** 取走并删除发给该用户的全部待处理信令；用于用例间隔离。 */
    private fun drain(auth: AuthResponse) {
        useSession(auth)
        runBlocking { ApiService.calls.getPendingSignaling(auth.token, false).getOrThrow() }
    }

    private fun pending(auth: AuthResponse, callId: String? = null, offersOnly: Boolean = false): List<SignalMessageDto> {
        useSession(auth)
        val all = runBlocking { ApiService.calls.getPendingSignaling(auth.token, offersOnly).getOrThrow() }
        return if (callId == null) all else all.filter { it.callId == callId }
    }

    private fun sendOk(
        from: AuthResponse,
        to: String,
        type: String,
        payload: String,
        callId: String,
        epoch: Long = 0,
        sequence: Long = 0,
        idempotencyKey: String = "",
    ) {
        useSession(from)
        val result = runBlocking {
            ApiService.calls.sendSignaling(
                token = from.token,
                toUserId = to,
                type = type,
                payload = payload,
                callId = callId,
                groupId = "",
                groupMemberIds = emptyList(),
                groupInvite = false,
                epoch = epoch,
                sequence = sequence,
                idempotencyKey = idempotencyKey,
            )
        }
        assertTrue("发送 $type 必须成功（callId=$callId）：${result.exceptionOrNull()}", result.isSuccess)
    }

    private fun hangUpOk(
        from: AuthResponse,
        to: String,
        callId: String,
        epoch: Long = 0,
        sequence: Long = 0,
        idempotencyKey: String = "",
    ) {
        useSession(from)
        val result = runBlocking {
            ApiService.calls.hangUpCall(
                token = from.token,
                toUserId = to,
                callId = callId,
                groupId = "",
                groupMemberIds = emptyList(),
                epoch = epoch,
                sequence = sequence,
                idempotencyKey = idempotencyKey,
            )
        }
        assertTrue("挂断必须成功（callId=$callId）：${result.exceptionOrNull()}", result.isSuccess)
    }

    /** 注册一个全新账号；用于「无共同会话」「被拉黑」这类必须不残留关系的准入用例。 */
    private fun registerFreshAccount(tag: String): Creds {
        val email = "e2e-signal-$tag-${UUID.randomUUID().toString().take(10)}@example.com"
        val result = call(
            "POST",
            "/api/auth/register",
            token = null,
            body = """{"name":"E2E $tag","email":"$email","password":"password123"}""",
        )
        assertEquals("注册必须 200；body=${result.body}", 200, result.code)
        val obj = result.jsonObject() ?: error("注册响应不是 JSON：${result.body}")
        return Creds(
            token = obj["token"]!!.jsonPrimitive.content,
            userId = obj["userId"]!!.jsonPrimitive.content,
        )
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun anOfferAnswerAndHangUpCompleteTheCallInBothDirections() {
        val caller = login("alex@example.com", "u1")
        val callee = login("alice@example.com", "u2")
        ensureDirectChat(caller, callee)
        drain(caller)
        drain(callee)

        val callId = newCallId()
        val offer = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=e2e\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        sendOk(caller, callee.userId, "offer", offer, callId, epoch = 1, sequence = 1)

        val incoming = pending(callee, callId)
        assertEquals("被叫必须只收到这一通来电；实际=$incoming", 1, incoming.size)
        incoming.single().also {
            assertEquals("offer", it.type)
            assertEquals("offer 必须原样透传", offer, it.payload)
            assertEquals("fromUserId 必须是主叫", caller.userId, it.fromUserId)
            assertEquals(callId, it.callId)
            assertEquals(1L, it.epoch)
            assertEquals(1L, it.sequence)
        }

        val answer = "v=0\r\no=- 2 2 IN IP4 127.0.0.1\r\ns=e2e-answer\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        sendOk(callee, caller.userId, "answer", answer, callId, epoch = 1, sequence = 2)
        val atCaller = pending(caller, callId)
        assertEquals("主叫必须收到 answer；实际=$atCaller", 1, atCaller.size)
        atCaller.single().also {
            assertEquals("answer", it.type)
            assertEquals(answer, it.payload)
            assertEquals("fromUserId 必须是被叫", callee.userId, it.fromUserId)
        }

        // ICE 配置：STUN 必下发；TURN 只有在服务端配置了 TURN_URLS 时才开启，开启就必须带完整凭证。
        useSession(caller)
        val ice = runBlocking { ApiService.calls.getIceConfig(caller.token).getOrThrow() }
        assertTrue("ICE 必须至少下发 STUN；实际=$ice", ice.iceServers.isNotEmpty())
        assertTrue(
            "STUN 服务器必须存在；实际=$ice",
            ice.iceServers.any { server -> server.urls.any { it.startsWith("stun:") } },
        )
        assertTrue("expiresAt 必须在未来；实际=${ice.expiresAt}", ice.expiresAt > System.currentTimeMillis())
        if (ice.turnEnabled) {
            val turn = ice.iceServers.firstOrNull { server -> server.urls.any { it.startsWith("turn:") || it.startsWith("turns:") } }
            assertNotNull("turnEnabled=true 时必须下发 TURN 服务器；实际=$ice", turn)
            assertTrue("TURN 必须带用户名", turn!!.username.isNotBlank())
            assertTrue("TURN 必须带凭证", turn.credential.isNotBlank())
        }

        hangUpOk(caller, callee.userId, callId, epoch = 1, sequence = 3)
        val hangUp = pending(callee, callId)
        assertEquals("被叫必须收到终端信令；实际=$hangUp", 1, hangUp.size)
        hangUp.single().also {
            assertEquals("hang-up", it.type)
            assertEquals("", it.payload)
            assertEquals(caller.userId, it.fromUserId)
            assertEquals(callId, it.callId)
        }
        assertTrue("挂断后主叫侧没有残留信令", pending(caller, callId).isEmpty())
        assertTrue("pending 是取走即删：再拉一次必须为空", pending(callee, callId).isEmpty())
    }

    @Test
    fun aRejectedCallDeliversRejectToTheCaller() {
        val caller = login("alice@example.com", "u2")
        val callee = login("alex@example.com", "u1")
        ensureDirectChat(caller, callee)
        drain(caller)
        drain(callee)

        val callId = newCallId()
        sendOk(caller, callee.userId, "offer", "v=0\r\ns=e2e-reject\r\n", callId, epoch = 2, sequence = 1)
        assertEquals("被叫先看到来电", 1, pending(callee, callId).size)

        sendOk(callee, caller.userId, "reject", "", callId, epoch = 2, sequence = 2)
        val reject = pending(caller, callId)
        assertEquals("主叫必须收到拒接；实际=$reject", 1, reject.size)
        reject.single().also {
            assertEquals("reject", it.type)
            assertEquals("拒接不需要 payload", "", it.payload)
            assertEquals(callee.userId, it.fromUserId)
            assertEquals(callId, it.callId)
        }
        assertFalse("被叫侧不应收到自己发的 reject", pending(callee, callId).any { it.type == "reject" })
    }

    @Test
    fun aClientSideTimeoutHangUpClearsTheOfferBeforeTheCalleePolls() {
        val caller = login("alex@example.com", "u1")
        val callee = login("alice@example.com", "u2")
        ensureDirectChat(caller, callee)
        drain(caller)
        drain(callee)

        // 服务端没有超时执行器：客户端的闹钟超时后自己发 hang-up，服务端负责把同 call 的
        // 未取走 offer 一起清掉。被叫在超时后冷启动时只能看到终端信令，不能弹幽灵来电。
        val callId = newCallId()
        sendOk(caller, callee.userId, "offer", "v=0\r\ns=e2e-timeout\r\n", callId, epoch = 3, sequence = 1)
        hangUpOk(caller, callee.userId, callId, epoch = 3, sequence = 2)

        val coldStart = pending(callee, callId, offersOnly = true)
        assertEquals("冷启动（offersOnly=true）必须只拿到终端信令；实际=$coldStart", 1, coldStart.size)
        assertEquals("hang-up", coldStart.single().type)
        assertTrue("旧 offer 必须已被清掉", coldStart.none { it.type == "offer" })
        assertTrue("普通拉取也已经没有 offer", pending(callee, callId).isEmpty())
    }

    @Test
    fun duplicateHangUpsCollapseIntoExactlyOneTerminalSignal() {
        val caller = login("alice@example.com", "u2")
        val callee = login("alex@example.com", "u1")
        ensureDirectChat(caller, callee)
        drain(caller)
        drain(callee)

        val callId = newCallId()
        sendOk(caller, callee.userId, "offer", "v=0\r\ns=e2e-repeat\r\n", callId, epoch = 4, sequence = 1)
        val key = "hang-$callId"
        hangUpOk(caller, callee.userId, callId, epoch = 4, sequence = 2, idempotencyKey = key)
        // 客户端重试（同幂等键 + 同 epoch/sequence）不能造出第二条终端信令。
        hangUpOk(caller, callee.userId, callId, epoch = 4, sequence = 2, idempotencyKey = key)
        // 不带幂等键的第三次挂断会落新行，但「终端清同 call 旧信令」仍只留最后一条。
        hangUpOk(caller, callee.userId, callId, epoch = 4, sequence = 3)

        val signals = pending(callee, callId)
        assertEquals("重复挂断只能留一条终端信令；实际=$signals", 1, signals.size)
        assertEquals("hang-up", signals.single().type)
        assertTrue("同 call 的 offer 必须已被清掉", signals.none { it.type == "offer" })
    }

    @Test
    fun epochSequenceGateRejectsStaleSignalsAndAcceptsTheNextEpoch() {
        val caller = login("alex@example.com", "u1")
        val callee = login("alice@example.com", "u2")
        ensureDirectChat(caller, callee)
        drain(caller)
        drain(callee)

        val callId = newCallId()
        sendOk(
            caller, callee.userId, "ice-candidate",
            "candidate:1 1 UDP 2122260223 192.0.2.1 54400 typ host", callId, epoch = 5, sequence = 10,
        )
        val stale = call(
            "POST",
            "/api/signaling/send",
            caller.token,
            """{"toUserId":"${callee.userId}","type":"offer","payload":"v=0\r\n","callId":"$callId","epoch":5,"sequence":9}""",
        )
        assertEquals("落后的 (epoch,sequence) 必须 409；body=${stale.body}", 409, stale.code)
        assertEquals("CALL_SIGNAL_STALE", stale.errorCode())

        sendOk(caller, callee.userId, "offer", "v=0\r\ns=next-epoch\r\n", callId, epoch = 6, sequence = 1)
        val delivered = pending(callee, callId)
        assertEquals("新 epoch 必须恢复投递；实际=$delivered", 2, delivered.size)
        assertEquals(
            "投递必须按 epoch→sequence 排序",
            listOf("ice-candidate" to 5L, "offer" to 6L),
            delivered.map { it.type to it.epoch },
        )
        assertEquals(listOf(10L, 1L), delivered.map { it.sequence })
    }

    @Test
    fun signalingValidationUsesSpecificResultsForSelfUnknownInvalidAndBlockedTargets() {
        val a = login("alex@example.com", "u1")
        val callId = newCallId()

        assertError(
            call(
                "POST", "/api/signaling/send", a.token,
                """{"toUserId":"${a.userId}","type":"offer","payload":"v=0\r\n","callId":"$callId"}""",
            ),
            400,
            "不能向自己发送信令",
        )
        assertError(
            call(
                "POST", "/api/signaling/send", a.token,
                """{"toUserId":"u-no-such-user","type":"offer","payload":"v=0\r\n","callId":"$callId"}""",
            ),
            404,
            "信令目标用户不存在",
        )
        assertError(
            call(
                "POST", "/api/signaling/send", a.token,
                """{"toUserId":"u2","type":"CALL_OFFER","payload":"v=0\r\n","callId":"$callId"}""",
            ),
            400,
            "信令内容无效",
        )
        assertError(
            call(
                "POST", "/api/signaling/send", a.token,
                """{"toUserId":"u2","type":"offer","payload":"v=0\r\n","callId":"bad.call.id"}""",
            ),
            400,
            "信令内容无效",
        )

        // 两个全新账号之间没有共同会话 → 1:1 信令必须 403。
        val lonelyA = registerFreshAccount("lonely-a")
        val lonelyB = registerFreshAccount("lonely-b")
        assertError(
            call(
                "POST", "/api/signaling/send", lonelyA.token,
                """{"toUserId":"${lonelyB.userId}","type":"offer","payload":"v=0\r\n","callId":"$callId"}""",
            ),
            403,
            "双方无共同会话，无法发送通话信令",
        )

        // 建会话后拉黑 → 双向阻断通话信令。
        val chat = call(
            "POST", "/api/chats", lonelyA.token,
            """{"participantIds":["${lonelyB.userId}"],"isGroup":false}""",
        )
        assertEquals("建会话必须 201；body=${chat.body}", 201, chat.code)
        val block = call("POST", "/api/users/block/${lonelyB.userId}", lonelyA.token)
        assertEquals("拉黑必须 200；body=${block.body}", 200, block.code)
        assertError(
            call(
                "POST", "/api/signaling/send", lonelyA.token,
                """{"toUserId":"${lonelyB.userId}","type":"offer","payload":"v=0\r\n","callId":"$callId"}""",
            ),
            403,
            "无法与已屏蔽的用户发送通话信令",
        )
    }
}
