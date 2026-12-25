package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubInboxProcessor
import com.maodouchat.server.plugins.ActivityPubOutboundSigner
import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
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

/**
 * **签名钥的属主必须就是活动里的 `actor`**。
 *
 * 验签只证明"这把钥的持有者签了这段内容"，**不能**证明"这个 actor 发了它"：
 * 任何实例都能用自己的钥签名、却在 body 里写别人的 `actor`。此前少了这一步绑定，
 * 而 `federation_followers` 正是按 `actor` 落库的——于是"伪造订阅者"只需要改一个字段。
 *
 * 三个用例：① 正常 actor 被接受（对照）；② body 里的 actor 换成别人 → 拒绝；
 * ③ 三个活动类型（Follow / Undo / Accept）都要拦，不能只拦 Follow。
 */
class ActivityPubActorKeyMismatchTest {

    private val now = 1_700_000_000_000L
    private val date = DateTimeFormatter.RFC_1123_DATE_TIME
        .format(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneOffset.UTC))

    private val attacker = "https://evil.test/users/mallory"
    private val attackerKeyId = "$attacker#main-key"
    private val victim = "https://victim.test/users/alice"
    private val channelActor = "https://a.test/ap/channels/news"

    private fun newKey(): KeyPair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()

    private fun pemOf(pair: KeyPair): String =
        "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
            "\n-----END PUBLIC KEY-----"

    private fun processorWith(key: KeyPair): ActivityPubInboxProcessor = ActivityPubInboxProcessor(
        localBaseUrl = "https://a.test",
        resolveKey = { id ->
            if (id == attackerKeyId) {
                Result.success(
                    ActivityPubRemoteKeyResolver.ResolvedKey(
                        keyId = attackerKeyId,
                        ownerUri = attacker,          // **钥的属主是攻击者**
                        publicKeyPem = pemOf(key),
                    ),
                )
            } else {
                Result.failure(IllegalStateException("unknown key $id"))
            }
        },
        clock = { now },
    )

    private fun send(key: KeyPair, processor: ActivityPubInboxProcessor, body: String) = runBlocking {
        val bytes = body.toByteArray()
        val headers = ActivityPubOutboundSigner.buildSignedHeaders(
            method = "POST",
            path = "/ap/channels/news/inbox",
            host = "a.test",
            dateHeader = date,
            body = bytes,
            keyId = attackerKeyId,
            privateKey = key.private,
        )
        processor.process("POST", "/ap/channels/news/inbox", headers, bytes)
    }

    @Test
    fun `actor equal to key owner is accepted`() {
        val key = newKey()
        val outcome = send(
            key,
            processorWith(key),
            """{"type":"Follow","actor":"$attacker","object":"$channelActor"}""",
        )
        assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(outcome, "actor 与钥属主一致时应接受")
    }

    @Test
    fun `follow claiming another actor is rejected`() {
        val key = newKey()
        val outcome = send(
            key,
            processorWith(key),
            """{"type":"Follow","actor":"$victim","object":"$channelActor"}""",
        )
        val rejected = assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(outcome)
        assertEquals(ActivityPubInboxProcessor.RejectReason.ACTOR_KEY_MISMATCH, rejected.reason)
    }

    @Test
    fun `undo and accept claiming another actor are rejected too`() {
        val key = newKey()
        val undo = send(
            key,
            processorWith(key),
            """{"type":"Undo","actor":"$victim","object":{"type":"Follow","actor":"$victim","object":"$channelActor"}}""",
        )
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.ACTOR_KEY_MISMATCH,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(undo).reason,
            "Undo 也必须绑定 actor",
        )
        val accept = send(
            key,
            processorWith(key),
            // Accept 的内层 Follow 必须是"**本实例**的 actor 关注了对端"（见 `parseAccept` 的注释），
            // 所以这里把 follower 写成 a.test 上的用户、object 写对端——这样才会走到 actor 绑定校验。
            """{"type":"Accept","actor":"$victim","object":{"type":"Follow","actor":"https://a.test/users/me","object":"https://b.test/ap/channels/other"}}""",
        )
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.ACTOR_KEY_MISMATCH,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(accept).reason,
            "Accept 也必须绑定 actor",
        )
    }
}
