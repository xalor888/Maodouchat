package com.maodouchat.e2e

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.ConversationSnapshotV2Dto
import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.core.model.GroupMemberDto
import com.maodouchat.core.model.PendingEnvelopeV2Dto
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
import com.maodouchat.network.api.GroupApiClient
import com.maodouchat.network.api.MessagingApiClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 群成员管理协议闭环（真客户端 ↔ 真服务端，真实 HTTP + 真实 libsignal 加密）。
 *
 * 与 [TwoAccountHttpRoundTripTest] 的账号刻意错开：那套夹具已经给 u1/u2 注册并审批了第二台设备，
 * 本类复用同一台服务端时再拿到的是 PENDING 设备、需要另一台已确认设备的私钥才能审批。这里改用
 * 从未被其它类碰过的种子账号 u4/u5/u6（elena / sarah / arthur），每个账号都是首设备，服务端
 * 按策略自动 CONFIRMED，不需要任何审批旁路。
 *
 * 全部断言走真实端点，不 mock：
 * 1. 邀请到达 → 接受 → 成员列表可见（OWNER/MEMBER 角色）；
 * 2. 踢人后本人失去会话访问，且再发消息返回具体错误码 NOT_PARTICIPANT；
 * 3. 角色变更只有群主能做；管理员不能动群主；不能对自己执行移除；
 * 4. 群主转让后权限真的换手（旧群主变 ADMIN、动不了新群主，新群主能踢人）；
 * 5. 主动退群后不再收到该群消息（用真实 sender key 加密的群消息做对照）；
 * 6. 群主未转让前不能退群（409 GROUP_OWNER_TRANSFER_REQUIRED）。
 */
@RunWith(AndroidJUnit4::class)
class GroupMembershipHttpE2ETest {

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

    private class Account(
        val auth: AuthResponse,
        val protocol: SignalProtocol,
    ) {
        val token get() = auth.token
        val userId get() = auth.userId
        val deviceId get() = protocol.context.localDeviceId
    }

    private class Fixture(val owner: Account, val memberB: Account, val memberC: Account)

    private data class TestGroup(val chatId: String)

    private data class HttpResult(val code: Int, val body: String) {
        fun errorCode(): String? = runCatching {
            Json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.content
        }.getOrNull()
    }

    private companion object {
        private var fixture: Fixture? = null

        @Volatile
        private var fixtureFailure: Throwable? = null

        @Volatile
        private var lastDatabase: AppDatabase? = null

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

    // ---------------------------------------------------------------- fixture

    private fun ensureFixture(): Fixture = runBlocking {
        fixture?.let { return@runBlocking it }
        fixtureFailure?.let { failure ->
            Assume.assumeNoException("群成员夹具已在本次运行中失败，跳过本用例避免放大成登录限流", failure)
        }
        try {
            val owner = loginAndBootstrapFirstDevice("elena@example.com", "u4")
            val memberB = loginAndBootstrapFirstDevice("sarah@example.com", "u5")
            val memberC = loginAndBootstrapFirstDevice("arthur@example.com", "u6")
            Fixture(owner, memberB, memberC).also { fixture = it }
        } catch (error: Throwable) {
            fixtureFailure = error
            throw error
        }
    }

    /** 登录种子账号并把它注册成**首设备**：服务端对每账号第一台设备自确认，无需审批。 */
    private suspend fun loginAndBootstrapFirstDevice(email: String, expectedUserId: String): Account {
        val auth = AuthApiClient.login(email, "password123", "").getOrThrow()
        check(auth.userId == expectedUserId) { "$email 应当是 $expectedUserId，实际 ${auth.userId}" }
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        lastDatabase = db
        val protocol = SignalProtocol(db.signalKeyDao(), db.identityTrustDao())
        useSession(auth)
        val bootstrapped = protocol.initialize(auth.token, auth.userId)
        val cause = protocol.lastInitializationFailure()
            ?.let { "${it::class.java.simpleName}: ${it.message}" }
            ?: "(initialize 没有记录异常)"
        check(bootstrapped) { "$email 首设备 bootstrap 失败；原因=$cause" }
        val devices = SignalKeyExchange.fetchDevices(auth.token, auth.userId, protocol.context.localDeviceId)
            .getOrThrow()
        val self = devices.firstOrNull { it.deviceId == protocol.context.localDeviceId }
            ?: error("$email 服务端上找不到刚注册的设备 ${protocol.context.localDeviceId}")
        check(self.status == "CONFIRMED") {
            "$email 首设备必须自动确认，实际 ${self.status}（devices=${devices.map { it.deviceId to it.status }}）"
        }
        return Account(auth, protocol)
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
        val builder = Request.Builder()
            .url(baseUrl() + path)
            .header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post(
                (body ?: "{}").toRequestBody("application/json".toMediaType()),
            )
            "PUT" -> builder.put(
                body?.toRequestBody("application/json".toMediaType())
                    ?: ByteArray(0).toRequestBody(null),
            )
            else -> error("unsupported method $method")
        }
        http.newCall(builder.build()).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    private fun assertError(result: HttpResult, expectedStatus: Int, expectedCode: String) {
        assertEquals("HTTP 状态；body=${result.body}", expectedStatus, result.code)
        assertEquals("错误码；body=${result.body}", expectedCode, result.errorCode())
    }

    /** 群名上限 50 字符，用短后缀保证每次运行互不冲突。 */
    private fun shortId(): String = UUID.randomUUID().toString().take(8)

    private fun createGroupInvitingBAndC(f: Fixture, name: String): TestGroup {
        useSession(f.owner.auth)
        val chat = runBlocking {
            ConversationApiClient.createChat(
                f.owner.token,
                participantIds = listOf(f.memberB.userId, f.memberC.userId),
                isGroup = true,
                groupName = name,
            ).getOrThrow()
        }
        check(chat.isGroup && chat.id.isNotBlank()) { "建群失败：$chat" }
        return TestGroup(chat.id)
    }

    /** 受邀方从**自己的收件箱**拿邀请并接受，模拟真机路径。 */
    private fun acceptIncomingInvitation(member: Account, chatId: String) {
        val invite = incomingInvitation(member, chatId)
        runBlocking { ApiService.acceptGroupInvitation(member.token, invite.id).getOrThrow() }
    }

    private fun incomingInvitation(member: Account, chatId: String) = run {
        useSession(member.auth)
        runBlocking {
            ApiService.getGroupInvitations(member.token).getOrThrow()
                .firstOrNull { it.chatId == chatId && it.status == "PENDING" }
        } ?: error("${member.userId} 的收件箱里没有群 $chatId 的 PENDING 邀请")
    }

    private fun createAcceptedGroup(f: Fixture, name: String): TestGroup {
        val group = createGroupInvitingBAndC(f, name)
        acceptIncomingInvitation(f.memberB, group.chatId)
        acceptIncomingInvitation(f.memberC, group.chatId)
        return group
    }

    private fun members(account: Account, chatId: String): List<GroupMemberDto> {
        useSession(account.auth)
        return runBlocking { GroupApiClient.getGroupMembers(account.token, chatId).getOrThrow() }
    }

    private fun roles(account: Account, chatId: String): Map<String, String> =
        members(account, chatId).associate { it.userId to it.role }

    private fun snapshot(account: Account, chatId: String): ConversationSnapshotV2Dto {
        useSession(account.auth)
        return runBlocking {
            MessagingApiClient.getConversationSnapshotV2(account.token, chatId).getOrThrow()
        }
    }

    private fun pendingFor(account: Account, chatId: String, messageId: String? = null): List<PendingEnvelopeV2Dto> {
        useSession(account.auth)
        return runBlocking {
            MessagingApiClient.getPendingInboxV2(account.token, 500).getOrThrow().envelopes
        }.filter { it.conversationId == chatId && (messageId == null || it.messageId == messageId) }
    }

    private fun drainInbox(account: Account) {
        useSession(account.auth)
        val pending = runBlocking {
            MessagingApiClient.getPendingInboxV2(account.token, 500).getOrThrow().envelopes
        }
        if (pending.isNotEmpty()) {
            runBlocking {
                MessagingApiClient.acknowledgeInboxV2(account.token, pending.map { it.envelopeId }).getOrThrow()
            }
        }
    }

    private fun PendingEnvelopeV2Dto.toInboxEntity(owner: Account) = MessagingV2InboxEntity(
        envelopeId = envelopeId,
        ownerUserId = owner.userId,
        deviceId = owner.deviceId,
        sequence = sequence,
        messageId = messageId,
        conversationId = conversationId,
        senderUserId = senderUserId,
        senderDeviceId = senderDeviceId,
        kind = kind,
        groupRevision = groupRevision,
        clientTimestamp = clientTimestamp,
        serverTimestamp = serverTimestamp,
        ciphertextType = ciphertextType,
        ciphertext = ciphertext,
    )

    /**
     * 用**真实 sender key** 往群里发一条文本（先分发、后文本），返回文本 messageId。
     * 与生产发送路径使用同一组 `SignalProtocol` API（`createGroupSenderKeyDistribution` /
     * `encryptGroupTextEnvelope`），不是手写密文。
     */
    private fun sendGroupText(sender: Account, chatId: String, body: String): String {
        val messageId = "gme2e-${UUID.randomUUID()}"
        val snap = snapshot(sender, chatId)
        val epoch = snap.memberRevision
        check(epoch > 0L) { "群 epoch 必须 >0，实际 $epoch" }
        val preparer = SignalMessagingV2EnvelopePreparer(
            signalProtocol = sender.protocol,
            snapshotProvider = { _, _ -> error("E2E 不使用 snapshotProvider") },
        )

        // ① sender key 分发（多接收者 pairwise 加密）。
        val distribution = sender.protocol.createGroupSenderKeyDistribution(chatId, epoch)
        val distributionJson = sender.protocol.envelopeCodec.buildSenderKeyDistributionEnvelope(
            groupId = chatId,
            distributionId = distribution.distributionId,
            message = distribution.message,
            epoch = epoch,
            senderDeviceId = sender.deviceId,
        )
        val targetUserIds = snap.targets.map { it.userId }.distinct()
        val encryptedDistribution = runBlocking {
            sender.protocol.encryptMultiRecipientContentEnvelopeWithTargets(
                token = sender.token,
                recipientIds = targetUserIds,
                plaintext = distributionJson,
                payloadType = "SENDER_KEY",
                includeCurrentUserDevices = true,
                requiredRecipientIds = targetUserIds.filterNot { it == sender.userId }.toSet(),
            ).getOrThrow()
        }
        sendEnvelopes(
            sender = sender,
            chatId = chatId,
            kind = "SENDER_KEY",
            messageId = "gme2e-dist-${UUID.randomUUID()}",
            epoch = epoch,
            envelopes = encryptedDistribution.ciphertexts.map {
                EncryptedDeviceEnvelopeRequestV2(
                    recipientUserId = it.userId,
                    recipientDeviceId = it.deviceId,
                    ciphertextType = preparer.wireCiphertextType(it.ciphertextType),
                    ciphertext = it.ciphertext,
                )
            },
        )

        // ② 群文本（sender key 信封，一份密文投给所有目标设备）。
        val contentJson = json.encodeToString(
            MessagingV2Content.serializer(),
            MessagingV2Content(version = 2, type = "TEXT", body = body),
        )
        val groupEnvelope = sender.protocol.encryptGroupTextEnvelope(chatId, contentJson, "TEXT", epoch).getOrThrow()
        sendEnvelopes(
            sender = sender,
            chatId = chatId,
            kind = "DATA",
            messageId = messageId,
            epoch = epoch,
            envelopes = snap.targets.map {
                EncryptedDeviceEnvelopeRequestV2(
                    recipientUserId = it.userId,
                    recipientDeviceId = it.deviceId,
                    ciphertextType = preparer.wireCiphertextType("SENDER_KEY"),
                    ciphertext = groupEnvelope,
                )
            },
        )
        return messageId
    }

    private fun sendEnvelopes(
        sender: Account,
        chatId: String,
        kind: String,
        messageId: String,
        epoch: Long,
        envelopes: List<EncryptedDeviceEnvelopeRequestV2>,
    ) {
        useSession(sender.auth)
        runBlocking {
            MessagingApiClient.sendMessageV2(
                sender.token,
                SendMessageRequestV2(
                    id = messageId,
                    conversationId = chatId,
                    kind = kind,
                    clientTimestamp = System.currentTimeMillis(),
                    groupRevision = epoch,
                    attachmentIds = emptyList(),
                    envelopes = envelopes,
                ),
            ).getOrThrow()
        }
    }

    // ---------------------------------------------------------------- tests

    @Test
    fun aGroupInvitationIsDeliveredAcceptedAndVisibleInTheMemberList() {
        val f = ensureFixture()
        val group = createGroupInvitingBAndC(f, "gme2e-inv-${shortId()}")

        // 建群后：只有群主在群里，两个受邀人各有一条 PENDING 邀请。
        assertEquals(
            "建群后成员列表应当只有群主",
            mapOf(f.owner.userId to "OWNER"),
            roles(f.owner, group.chatId),
        )
        val chatInvites = runBlocking {
            ApiService.getChatGroupInvitations(f.owner.token, group.chatId).getOrThrow()
        }
        assertEquals(
            "群内邀请列表应当有 B/C 两条 PENDING",
            setOf(f.memberB.userId, f.memberC.userId),
            chatInvites.filter { it.status == "PENDING" }.map { it.userId }.toSet(),
        )
        // 两个受邀人的收件箱各自能拿到自己那张 PENDING 邀请。
        val inviteB = incomingInvitation(f.memberB, group.chatId)
        val inviteC = incomingInvitation(f.memberC, group.chatId)
        assertEquals("B 的邀请必须指向该群", group.chatId, inviteB.chatId)
        assertEquals("C 的邀请必须指向同一个群", group.chatId, inviteC.chatId)

        acceptIncomingInvitation(f.memberB, group.chatId)
        assertEquals(
            "B 接受后应当变成 MEMBER",
            mapOf(f.owner.userId to "OWNER", f.memberB.userId to "MEMBER"),
            roles(f.owner, group.chatId),
        )

        acceptIncomingInvitation(f.memberC, group.chatId)
        assertEquals(
            "C 接受后群成员应当是 OWNER/MEMBER/MEMBER",
            mapOf(
                f.owner.userId to "OWNER",
                f.memberB.userId to "MEMBER",
                f.memberC.userId to "MEMBER",
            ),
            roles(f.owner, group.chatId),
        )

        // 成员自己看到的列表与群主一致（不是只有管理员能看）。
        assertEquals(
            "普通成员看到的成员列表必须与群主一致",
            roles(f.owner, group.chatId),
            roles(f.memberC, group.chatId),
        )
        // 重复接受同一张已处理的邀请必须被拒（409），且不能重复加人。
        val again = call("POST", "/api/group-invitations/${inviteB.id}/accept", f.memberB.token)
        assertEquals("重复接受已处理邀请必须 409；body=${again.body}", 409, again.code)
        assertTrue("重复接受的拒绝原因应是「邀请已处理」；body=${again.body}", again.body.contains("邀请已处理"))
        assertEquals("重复接受不得改变成员数", 3, members(f.owner, group.chatId).size)
    }

    @Test
    fun aKickedMemberLosesAccessAndRealSendIsRejectedWithNotParticipant() {
        val f = ensureFixture()
        val group = createAcceptedGroup(f, "gme2e-kick-${shortId()}")

        // 被踢前：C 是合法成员，先按真实协议准备一条群文本（本地 sender key 加密）。
        val staleSnapshot = snapshot(f.memberC, group.chatId)
        val staleEpoch = staleSnapshot.memberRevision
        f.memberC.protocol.createGroupSenderKeyDistribution(group.chatId, staleEpoch)
        val contentJson = json.encodeToString(
            MessagingV2Content.serializer(),
            MessagingV2Content(version = 2, type = "TEXT", body = "kicked-but-still-trying"),
        )
        val staleCiphertext = f.memberC.protocol
            .encryptGroupTextEnvelope(group.chatId, contentJson, "TEXT", staleEpoch)
            .getOrThrow()
        val staleTargets = staleSnapshot.targets
        assertTrue("被踢前 C 的快照必须包含 A/B 的设备", staleTargets.isNotEmpty())

        useSession(f.owner.auth)
        runBlocking { GroupApiClient.removeGroupMember(f.owner.token, group.chatId, f.memberC.userId).getOrThrow() }
        assertEquals(
            "踢人后成员列表只剩 A/B",
            mapOf(f.owner.userId to "OWNER", f.memberB.userId to "MEMBER"),
            roles(f.owner, group.chatId),
        )

        // 会话详情/快照/成员列表：被踢的人不能再看见这个群。
        val chatDetail = call("GET", "/api/chats/${group.chatId}", f.memberC.token)
        assertEquals("被踢成员读会话详情必须 404；body=${chatDetail.body}", 404, chatDetail.code)
        assertError(
            call("GET", "/api/v2/conversations/${group.chatId}/snapshot", f.memberC.token),
            403,
            "NOT_PARTICIPANT",
        )
        val memberList = call("GET", "/api/chats/${group.chatId}/members", f.memberC.token)
        assertEquals("被踢成员读成员列表必须 403；body=${memberList.body}", 403, memberList.code)

        // 用**被踢前**的真实快照 + 真实 sender key 密文发一条消息：必须在参与者闸门处被拒。
        val kickedSend = SendMessageRequestV2(
            id = "gme2e-kicked-${UUID.randomUUID()}",
            conversationId = group.chatId,
            kind = "DATA",
            clientTimestamp = System.currentTimeMillis(),
            groupRevision = staleEpoch,
            attachmentIds = emptyList(),
            envelopes = staleTargets.map {
                EncryptedDeviceEnvelopeRequestV2(
                    recipientUserId = it.userId,
                    recipientDeviceId = it.deviceId,
                    ciphertextType = "SENDER_KEY",
                    ciphertext = staleCiphertext,
                )
            },
        )
        assertError(
            call(
                "POST",
                "/api/v2/messages",
                f.memberC.token,
                json.encodeToString(SendMessageRequestV2.serializer(), kickedSend),
            ),
            403,
            "NOT_PARTICIPANT",
        )

        // 反向确认：这条消息没有落库（B 的收件箱里没有它）。
        assertTrue(
            "被拒绝的消息不得进入任何人的收件箱",
            pendingFor(f.memberB, group.chatId, kickedSend.id).isEmpty(),
        )
    }

    @Test
    fun onlyTheOwnerCanChangeRolesAndTheOwnerCannotBeRemoved() {
        val f = ensureFixture()
        val group = createAcceptedGroup(f, "gme2e-role-${shortId()}")

        // 群主把 B 提成管理员。
        useSession(f.owner.auth)
        runBlocking { GroupApiClient.updateMemberRole(f.owner.token, group.chatId, f.memberB.userId, "ADMIN").getOrThrow() }
        assertEquals("B 应当被提升为 ADMIN", "ADMIN", roles(f.owner, group.chatId)[f.memberB.userId])

        // 管理员没有「改角色」权限（只有群主可以）。
        assertError(
            call(
                "PUT",
                "/api/chats/${group.chatId}/members/${f.memberC.userId}/role",
                f.memberB.token,
                """{"role":"ADMIN"}""",
            ),
            403,
            "GROUP_PERMISSION_DENIED",
        )
        // 管理员不能移除群主。
        assertError(
            call("DELETE", "/api/chats/${group.chatId}/members/${f.owner.userId}", f.memberB.token),
            403,
            "GROUP_OWNER_PROTECTED",
        )
        // 普通成员不能移除别人。
        assertError(
            call("DELETE", "/api/chats/${group.chatId}/members/${f.memberB.userId}", f.memberC.token),
            403,
            "GROUP_PERMISSION_DENIED",
        )
        // 群主也不能移除自己（退群走 DELETE /api/chats/{id}）。
        assertError(
            call("DELETE", "/api/chats/${group.chatId}/members/${f.owner.userId}", f.owner.token),
            400,
            "GROUP_SELF_ACTION_NOT_ALLOWED",
        )

        // 群主降级 B，权限收回。
        useSession(f.owner.auth)
        runBlocking { GroupApiClient.updateMemberRole(f.owner.token, group.chatId, f.memberB.userId, "MEMBER").getOrThrow() }
        assertEquals("B 应当被降回 MEMBER", "MEMBER", roles(f.owner, group.chatId)[f.memberB.userId])
        assertError(
            call("DELETE", "/api/chats/${group.chatId}/members/${f.memberC.userId}", f.memberB.token),
            403,
            "GROUP_PERMISSION_DENIED",
        )
    }

    @Test
    fun ownershipTransferMovesRemovePowerAndTheNewOwnerIsProtected() {
        val f = ensureFixture()
        val group = createAcceptedGroup(f, "gme2e-own-${shortId()}")

        useSession(f.owner.auth)
        runBlocking { GroupApiClient.transferGroupOwnership(f.owner.token, group.chatId, f.memberB.userId).getOrThrow() }
        assertEquals(
            "转让后 B=OWNER、A=ADMIN",
            mapOf(
                f.owner.userId to "ADMIN",
                f.memberB.userId to "OWNER",
                f.memberC.userId to "MEMBER",
            ),
            roles(f.owner, group.chatId),
        )

        // 旧群主（现在是 ADMIN）动不了新群主。
        assertError(
            call("DELETE", "/api/chats/${group.chatId}/members/${f.memberB.userId}", f.owner.token),
            403,
            "GROUP_OWNER_PROTECTED",
        )
        // 非群主不能再转让。
        val transferAgain = call(
            "PUT",
            "/api/chats/${group.chatId}/members/${f.memberC.userId}/ownership",
            f.owner.token,
        )
        assertEquals("非群主转让必须 403；body=${transferAgain.body}", 403, transferAgain.code)
        assertTrue("转让拒绝原因必须是「只有群主可以转让群主身份」", transferAgain.body.contains("只有群主"))

        // 新群主真的拿到了踢人权限。
        useSession(f.memberB.auth)
        runBlocking { GroupApiClient.removeGroupMember(f.memberB.token, group.chatId, f.memberC.userId).getOrThrow() }
        assertEquals(
            "新群主踢掉 C 后成员只剩 A/B",
            mapOf(f.owner.userId to "ADMIN", f.memberB.userId to "OWNER"),
            roles(f.memberB, group.chatId),
        )
        assertError(
            call("GET", "/api/v2/conversations/${group.chatId}/snapshot", f.memberC.token),
            403,
            "NOT_PARTICIPANT",
        )

        // 转让回去：A 恢复 OWNER，B 变 ADMIN。
        useSession(f.memberB.auth)
        runBlocking { GroupApiClient.transferGroupOwnership(f.memberB.token, group.chatId, f.owner.userId).getOrThrow() }
        assertEquals(
            "转让回去后 A=OWNER、B=ADMIN",
            mapOf(f.owner.userId to "OWNER", f.memberB.userId to "ADMIN"),
            roles(f.owner, group.chatId),
        )
    }

    @Test
    fun aMemberWhoLeavesStopsReceivingGroupMessages() {
        val f = ensureFixture()
        val group = createAcceptedGroup(f, "gme2e-leave-${shortId()}")
        drainInbox(f.memberC)

        // C 自己退群：真实 DELETE /api/chats/{id}。
        val leave = call("DELETE", "/api/chats/${group.chatId}", f.memberC.token)
        assertEquals("退群必须成功；body=${leave.body}", 200, leave.code)
        assertEquals(
            "退群后成员只剩 A/B",
            mapOf(f.owner.userId to "OWNER", f.memberB.userId to "MEMBER"),
            roles(f.owner, group.chatId),
        )
        assertError(
            call("GET", "/api/v2/conversations/${group.chatId}/snapshot", f.memberC.token),
            403,
            "NOT_PARTICIPANT",
        )

        // A 用真实 sender key 往剩下的 A/B 群发一条文本。
        val body = "after-c-left-${UUID.randomUUID()}"
        val messageId = sendGroupText(f.owner, group.chatId, body)

        // B 必须收到并且能用真实 processor 解密出原文。
        val rows = pendingFor(f.memberB, group.chatId).sortedBy { it.sequence }
        assertTrue("B 必须收到分发 + 群文本，实际 ${rows.map { it.kind }}", rows.size >= 2)
        val sink = RecordingSink()
        val epoch = snapshot(f.memberB, group.chatId).memberRevision
        val processor = SignalMessagingV2EnvelopeProcessor(
            signalProtocol = f.memberB.protocol,
            domainSink = sink,
            groupRevisionProvider = { epoch },
            onSenderKeyMissing = { _, _ -> },
            inboxDao = null,
        )
        runBlocking { rows.forEach { processor.process(it.toInboxEntity(f.memberB)) } }
        assertEquals("B 必须解出且只解出一条原文", listOf(body), sink.bodies.filter { it == body })

        // C 已经不在群里：这条消息不得出现在它的收件箱。
        assertTrue(
            "退群成员不得再收到该群消息",
            pendingFor(f.memberC, group.chatId, messageId).isEmpty(),
        )
        assertTrue(
            "退群成员不得再收到 sender key 分发",
            pendingFor(f.memberC, group.chatId).none { it.kind == "SENDER_KEY" },
        )
    }

    @Test
    fun theOwnerMustTransferOwnershipBeforeLeaving() {
        val f = ensureFixture()
        val group = createAcceptedGroup(f, "gme2e-ownleave-${shortId()}")

        assertError(
            call("DELETE", "/api/chats/${group.chatId}", f.owner.token),
            409,
            "GROUP_OWNER_TRANSFER_REQUIRED",
        )
        assertEquals("退群失败后群主仍在群里", "OWNER", roles(f.owner, group.chatId)[f.owner.userId])

        useSession(f.owner.auth)
        runBlocking { GroupApiClient.transferGroupOwnership(f.owner.token, group.chatId, f.memberB.userId).getOrThrow() }
        val leave = call("DELETE", "/api/chats/${group.chatId}", f.owner.token)
        assertEquals("转让后原群主应当能退群；body=${leave.body}", 200, leave.code)
        assertError(
            call("GET", "/api/v2/conversations/${group.chatId}/snapshot", f.owner.token),
            403,
            "NOT_PARTICIPANT",
        )
        assertEquals(
            "原群主退群后成员是 B=OWNER、C=MEMBER",
            mapOf(f.memberB.userId to "OWNER", f.memberC.userId to "MEMBER"),
            roles(f.memberB, group.chatId),
        )
    }
}
