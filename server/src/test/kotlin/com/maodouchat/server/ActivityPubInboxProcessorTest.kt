package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubInboxProcessor
import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
import com.maodouchat.server.plugins.ActivityPubReplayGuard
import com.maodouchat.server.plugins.ActivityPubSignature
import java.security.KeyPairGenerator
import java.security.Signature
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

/** B1 第七片：inbox 流水线的顺序与拒绝原因。 */
class ActivityPubInboxProcessorTest {

    private val base = "https://a.test"
    private val actorUri = "https://b.test/users/bob"
    private val keyId = "$actorUri#main-key"
    private val pair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()
    private val pem = "-----BEGIN PUBLIC KEY-----\n" +
        Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
        "\n-----END PUBLIC KEY-----"

    private val followBody =
        """{"type":"Follow","actor":"$actorUri","object":"https://a.test/ap/channels/news"}""".toByteArray()

    private fun dateHeader(nowMillis: Long): String = DateTimeFormatter.RFC_1123_DATE_TIME
        .format(ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), ZoneOffset.UTC))

    private fun digest(body: ByteArray): String =
        "SHA-256=" + Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(body))

    private fun processor(
        now: Long,
        keyResult: Result<ActivityPubRemoteKeyResolver.ResolvedKey>? = null,
        guard: ActivityPubReplayGuard = ActivityPubReplayGuard(),
    ) = ActivityPubInboxProcessor(
        localBaseUrl = base,
        resolveKey = { keyResult ?: Result.success(ActivityPubRemoteKeyResolver.ResolvedKey(keyId, actorUri, pem)) },
        replayGuard = guard,
        clock = { now },
    )

    /** 构造一次签名正确的请求头。 */
    private fun signedHeaders(
        body: ByteArray,
        now: Long,
        path: String = "/ap/channels/news/inbox",
        method: String = "post",
        overrides: Map<String, String> = emptyMap(),
        tamperBodyAfterSigning: ByteArray? = null,
    ): Map<String, String> {
        val date = dateHeader(now)
        val signingString = "(request-target): $method $path\nhost: a.test\ndate: $date"
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(pair.private)
        signer.update(signingString.toByteArray())
        val signature = Base64.getEncoder().encodeToString(signer.sign())
        val base = mapOf(
            "host" to "a.test",
            "date" to date,
            "digest" to digest(tamperBodyAfterSigning ?: body),
            "signature" to """keyId="$keyId",headers="(request-target) host date",signature="$signature"""",
        )
        return base + overrides
    }

    @Test
    fun `accepts a correctly signed follow`() = runBlocking {
        val now = 1_700_000_000_000L
        val outcome = processor(now).process("POST", "/ap/channels/news/inbox", signedHeaders(followBody, now, method = "post"), followBody)

        val accepted = assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(outcome)
        assertEquals(actorUri, assertNotNull(accepted.follow).actorUri)
    }

    @Test
    fun `rejects missing and malformed signature headers`() = runBlocking {
        val now = 1_700_000_000_000L
        val headers = signedHeaders(followBody, now)

        assertEquals(
            ActivityPubInboxProcessor.RejectReason.MISSING_SIGNATURE,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(processor(now).process("POST", "/x", headers - "signature", followBody)).reason,
        )
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.BAD_SIGNATURE_HEADER,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                processor(now).process("POST", "/x", headers + ("signature" to """keyId="$keyId""""), followBody),
            ).reason,
        )
    }

    @Test
    fun `rejects tampered body via digest before signature work`() = runBlocking {
        val now = 1_700_000_000_000L
        // 头里 Digest 是对**原始** body 算的，实际发送被改过的 body → Digest 必须不匹配
        val tampered = """{"type":"Undo"}""".toByteArray()
        val headers = signedHeaders(followBody, now)

        assertEquals(
            ActivityPubInboxProcessor.RejectReason.DIGEST_MISMATCH,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                processor(now).process("POST", "/ap/channels/news/inbox", headers, tampered),
            ).reason,
        )
    }

    @Test
    fun `rejects stale date and unresolved key`() = runBlocking {
        val now = 1_700_000_000_000L
        val stale = signedHeaders(followBody, now - 3_600_000L)
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.CLOCK_SKEW,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                processor(now).process("POST", "/ap/channels/news/inbox", stale, followBody),
            ).reason,
        )

        val unresolved = processor(now, keyResult = Result.failure(IllegalStateException("no key")))
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.KEY_UNRESOLVED,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                unresolved.process("POST", "/ap/channels/news/inbox", signedHeaders(followBody, now), followBody),
            ).reason,
        )
    }

    @Test
    fun `rejects bad signature and replays`() = runBlocking {
        val now = 1_700_000_000_000L
        val wrongPath = signedHeaders(followBody, now, path = "/ap/channels/news/inbox")
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.SIGNATURE_INVALID,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                processor(now).process("POST", "/ap/channels/other/inbox", wrongPath, followBody),
            ).reason,
            "(request-target) 变了签名必须失效",
        )

        val guard = ActivityPubReplayGuard()
        val p = processor(now, guard = guard)
        val headers = signedHeaders(followBody, now)
        assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(p.process("POST", "/ap/channels/news/inbox", headers, followBody))
        assertEquals(
            ActivityPubInboxProcessor.RejectReason.REPLAYED,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(p.process("POST", "/ap/channels/news/inbox", headers, followBody)).reason,
        )
    }

    @Test
    fun `rejects unsupported activity types`() = runBlocking {
        val now = 1_700_000_000_000L
        val likeBody = """{"type":"Like","actor":"$actorUri","object":"https://a.test/ap/channels/news"}""".toByteArray()

        assertEquals(
            ActivityPubInboxProcessor.RejectReason.UNSUPPORTED_ACTIVITY,
            assertIs<ActivityPubInboxProcessor.Outcome.Rejected>(
                processor(now).process("POST", "/ap/channels/news/inbox", signedHeaders(likeBody, now), likeBody),
            ).reason,
        )
    }

    @Test
    fun `accepts an incoming Accept so peers do not retry forever`() = runBlocking {
        val now = 1_700_000_000_000L
        val acceptBody =
            """{"type":"Accept","actor":"https://b.test/users/bob","object":{"type":"Follow","actor":"https://a.test/u/alice","object":"https://a.test/ap/channels/news"}}""".toByteArray()

        val outcome = processor(now).process(
            "POST",
            "/ap/channels/news/inbox",
            signedHeaders(acceptBody, now),
            acceptBody,
        )

        val accepted = assertIs<ActivityPubInboxProcessor.Outcome.Accepted>(outcome)
        assertEquals("https://a.test/ap/channels/news", assertNotNull(accepted.accept).followObjectUri)
    }
}
