package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryWorker
import com.maodouchat.server.plugins.ActivityPubFederationService
import com.maodouchat.server.plugins.ActivityPubHttpSender
import com.maodouchat.server.plugins.ActivityPubInboxProcessor
import com.maodouchat.server.plugins.ActivityPubOutboundSigner
import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
import com.maodouchat.server.plugins.ActivityPubReplayGuard
import com.maodouchat.server.plugins.InMemoryActivityPubDeliveryQueue
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.NamedParameterSpec
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **双实例端到端回路**（B1 的集成验证，进程内跑通，不需要两台机器）。
 *
 * 场景与真实联邦完全一致，只是把网络换成了函数调用：
 *
 * 1. `b.test` 的 user `bob` 向 `a.test` 的频道 `news` 发 `Follow`（用 B 的私钥签名）；
 * 2. A 侧走完整入站流水线（Signature → Digest → 时钟 → 取 B 公钥 → 验签 → 重放 → 解析）；
 * 3. A 用 `acceptFollow` 生成 `Accept`，**投递地址来自 B 的 actor 文档**里的 `inbox`；
 * 4. A 的 worker 走真实 `ActivityPubHttpSender`（真签名）把 `Accept` 发到 B 的 inbox；
 * 5. B 侧再走一遍完整入站流水线，最终解析出 `Accept` —— 回路闭合。
 *
 * 这个测试的意义：此前每一片都只在自己的单测里"看起来对"，只有把两侧接起来
 * （尤其是 `(request-target)`、`host`、`Digest` 在两侧必须完全一致）才能证明真能互通。
 */
class ActivityPubTwoInstanceLoopTest {

    private val now = 1_700_000_000_000L
    private val date = DateTimeFormatter.RFC_1123_DATE_TIME
        .format(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneOffset.UTC))

    private fun newKey(): KeyPair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()

    private fun pemOf(pair: KeyPair): String =
        "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
            "\n-----END PUBLIC KEY-----"

    private fun actorDoc(actorUri: String, keyId: String, pem: String, inbox: String): String =
        """{"id":"$actorUri","inbox":"$inbox","publicKey":{"id":"$keyId","owner":"$actorUri","publicKeyPem":"${pem.replace("\n", "\\n")}"}}"""

    @Test
    fun `follow from B is accepted by A and the Accept is delivered back to B`() = runBlocking {
        val keyA = newKey()
        val keyB = newKey()

        val actorA = "https://a.test/ap/channels/news"
        val keyIdA = "$actorA#main-key"
        val inboxA = "https://a.test/ap/channels/news/inbox"

        val actorB = "https://b.test/users/bob"
        val keyIdB = "$actorB#main-key"
        val inboxB = "https://b.test/users/bob/inbox"

        // 两个实例各自的 actor 文档（真实场景由对端 HTTP 提供）
        val docs = mapOf(
            actorA to actorDoc(actorA, keyIdA, pemOf(keyA), inboxA),
            actorB to actorDoc(actorB, keyIdB, pemOf(keyB), inboxB),
        )

        fun resolverFor(): ActivityPubRemoteKeyResolver = ActivityPubRemoteKeyResolver(
            fetch = { uri -> docs[uri]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("no doc $uri")) },
            clock = { now },
        )

        val processorA = ActivityPubInboxProcessor(
            localBaseUrl = "https://a.test",
            resolveKey = resolverFor()::resolve,
            replayGuard = ActivityPubReplayGuard(clock = { now }),
            clock = { now },
        )
        val processorB = ActivityPubInboxProcessor(
            localBaseUrl = "https://b.test",
            resolveKey = resolverFor()::resolve,
            replayGuard = ActivityPubReplayGuard(clock = { now }),
            clock = { now },
        )

        // ── 1/2：B 发 Follow 给 A ──────────────────────────────────
        val followBody = """{"type":"Follow","actor":"$actorB","object":"$actorA"}""".toByteArray()
        val followHeaders = ActivityPubOutboundSigner.buildSignedHeaders(
            method = "POST",
            path = "/ap/channels/news/inbox",
            host = "a.test",
            dateHeader = date,
            body = followBody,
            keyId = keyIdB,
            privateKey = keyB.private,
        )
        val followOutcome = processorA.process("POST", "/ap/channels/news/inbox", followHeaders, followBody)
        val acceptedFollow = assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(followOutcome, "A 应接受 B 的 Follow")
        assertNotNull(acceptedFollow.follow)

        // ── 3/4：A 回 Accept，并经真签名投递到 B ────────────────────
        val queue = InMemoryActivityPubDeliveryQueue()
        val sender = ActivityPubHttpSender(
            keyId = keyIdA,
            privateKey = { keyA.private },
            hostFor = { uri -> runCatching { java.net.URI(uri).host }.getOrNull() },
            dateHeader = { date },
            post = { uri, headers, body ->
                // 这里是"网络"：把请求原样交给 B 的入站流水线
                val path = runCatching { java.net.URI(uri).rawPath }.getOrNull().orEmpty()
                when (processorB.process("POST", path, headers, body)) {
                    is ActivityPubInboxProcessor.Outcome.Accepted -> 202
                    is ActivityPubInboxProcessor.Outcome.Rejected -> 401
                }
            },
        )
        val service = ActivityPubFederationService(
            queue = queue,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queue, sender = sender.sender(), clock = { now }, jitter = { 0.0 }),
            inboxProcessor = processorA,
            actorInboxResolver = { actorUri ->
                docs[actorUri]?.let { com.maodouchat.server.plugins.ActivityPubActivities.parseActorInbox(it) }
            },
            clock = { now },
        )

        assertTrue(
            service.acceptFollow(acceptedFollow.follow, actorA, "https://a.test/ap/accept/1"),
            "A 应把 Accept 排进队列（地址来自 B 的 actor 文档）",
        )
        val pump = service.pumpDeliveries()
        assertEquals(1, pump.delivered, "Accept 必须真的被投递成功（B 侧返回 202）")
        assertEquals(0, service.backlog())
    }

    /**
     * 反方向：A 主动关注 B 的频道 → B 回 Accept → A 解析出 Accepted(accept)。
     *
     * 这条用例的作用不只是覆盖 `followRemote`：它把**出站 Follow → 对端 Accept → 本端解析 Accept**
     * 整条链路走通，而这正是 `parseAccept` 里最容易搞错方向的地方（Round 225 就修过一次）。
     */
    @Test
    fun `followRemote from A is accepted by B and the Accept comes back to A`() = runBlocking {
        val keyA = newKey()
        val keyB = newKey()

        val actorA = "https://a.test/users/alice"
        val keyIdA = "$actorA#main-key"
        val inboxA = "https://a.test/users/alice/inbox"
        val channelB = "https://b.test/ap/channels/news"
        val keyIdB = "$channelB#main-key"
        val inboxB = "https://b.test/ap/channels/news/inbox"

        val docs = mapOf(
            actorA to actorDoc(actorA, keyIdA, pemOf(keyA), inboxA),
            channelB to actorDoc(channelB, keyIdB, pemOf(keyB), inboxB),
        )
        fun resolver() = ActivityPubRemoteKeyResolver(
            fetch = { uri -> docs[uri]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("no doc $uri")) },
            clock = { now },
        )
        val processorA = ActivityPubInboxProcessor(
            localBaseUrl = "https://a.test",
            resolveKey = resolver()::resolve,
            replayGuard = ActivityPubReplayGuard(clock = { now }),
            clock = { now },
        )
        val processorB = ActivityPubInboxProcessor(
            localBaseUrl = "https://b.test",
            resolveKey = resolver()::resolve,
            replayGuard = ActivityPubReplayGuard(clock = { now }),
            clock = { now },
        )

        // A 侧：followRemote 生成 Follow 并投给 B；B 的处理结果在"网络"里被捕获
        var bSaw: ActivityPubInboxProcessor.Outcome? = null
        val queueA = InMemoryActivityPubDeliveryQueue()
        val senderA = ActivityPubHttpSender(
            keyId = keyIdA,
            privateKey = { keyA.private },
            hostFor = { uri -> runCatching { java.net.URI(uri).host }.getOrNull() },
            dateHeader = { date },
            post = { uri, headers, body ->
                val path = runCatching { java.net.URI(uri).rawPath }.getOrNull().orEmpty()
                val outcome = processorB.process("POST", path, headers, body)
                bSaw = outcome
                when (outcome) {
                    is ActivityPubInboxProcessor.Outcome.Accepted -> 202
                    is ActivityPubInboxProcessor.Outcome.Rejected -> 401
                }
            },
        )
        val serviceA = ActivityPubFederationService(
            queue = queueA,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queueA, sender = senderA.sender(), clock = { now }, jitter = { 0.0 }),
            inboxProcessor = processorA,
            actorInboxResolver = { actorUri -> docs[actorUri]?.let { com.maodouchat.server.plugins.ActivityPubActivities.parseActorInbox(it) } },
            clock = { now },
        )

        assertTrue(serviceA.followRemote(channelB, actorA, "https://a.test/f/9"), "应能把 Follow 入队")
        assertEquals(1, serviceA.pumpDeliveries().delivered, "Follow 必须真的投到 B（B 返回 202）")
        val accepted = assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(bSaw, "B 应接受 A 的 Follow")

        val queueB = InMemoryActivityPubDeliveryQueue()
        val senderB = ActivityPubHttpSender(
            keyId = keyIdB,
            privateKey = { keyB.private },
            hostFor = { uri -> runCatching { java.net.URI(uri).host }.getOrNull() },
            dateHeader = { date },
            post = { uri, headers, body ->
                val path = runCatching { java.net.URI(uri).rawPath }.getOrNull().orEmpty()
                when (processorA.process("POST", path, headers, body)) {
                    is ActivityPubInboxProcessor.Outcome.Accepted -> 202
                    is ActivityPubInboxProcessor.Outcome.Rejected -> 401
                }
            },
        )
        val serviceB = ActivityPubFederationService(
            queue = queueB,
            deliveryWorker = ActivityPubDeliveryWorker(queue = queueB, sender = senderB.sender(), clock = { now }, jitter = { 0.0 }),
            inboxProcessor = processorB,
            actorInboxResolver = { actorUri -> docs[actorUri]?.let { com.maodouchat.server.plugins.ActivityPubActivities.parseActorInbox(it) } },
            clock = { now },
        )
        assertTrue(serviceB.acceptFollow(assertNotNull(accepted.follow), channelB, "https://b.test/ap/accept/9"))
        assertEquals(1, serviceB.pumpDeliveries().delivered, "Accept 必须真的投回 A")
    }
}
