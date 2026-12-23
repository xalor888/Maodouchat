package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubDeliveryQueue
import com.maodouchat.server.plugins.ActivityPubHttpSender
import com.maodouchat.server.plugins.ActivityPubSignature
import java.security.KeyPairGenerator
import java.security.spec.NamedParameterSpec
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityPubHttpSenderTest {

    private val pair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()
    private val pem = "-----BEGIN PUBLIC KEY-----\n" +
        Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
        "\n-----END PUBLIC KEY-----"

    private fun pending(uri: String = "https://b.test/ap/channels/x/inbox") = ActivityPubDeliveryQueue.Pending(
        inboxUri = uri,
        activityId = "a-1",
        payload = """{"type":"Follow"}""",
        attempts = 0,
        nextAttemptAtMs = 0,
    )

    private fun sender(
        status: Int = 202,
        captured: MutableMap<String, Any?> = mutableMapOf(),
    ) = ActivityPubHttpSender(
        keyId = "https://a.test/ap/channels/news#main-key",
        privateKey = { pair.private },
        hostFor = { uri -> java.net.URI(uri).host },
        dateHeader = { "Tue, 23 Dec 2026 12:00:00 GMT" },
        post = { uri, headers, body ->
            captured["uri"] = uri
            captured["headers"] = headers
            captured["body"] = body
            status
        },
    )

    @Test
    fun `delivers with a verifiable signature over the real path`() = runBlocking {
        val captured = mutableMapOf<String, Any?>()
        assertTrue(sender(202, captured).deliver(pending()))

        @Suppress("UNCHECKED_CAST")
        val headers = captured["headers"] as Map<String, String>
        assertEquals("application/activity+json", headers["content-type"])
        assertEquals("b.test", headers["host"])

        val fields = ActivityPubSignature.parseHeader(headers["signature"])!!
        val body = captured["body"] as ByteArray
        assertTrue(ActivityPubSignature.verifyDigest(body, headers["digest"]), "Digest 必须覆盖真实 body")

        val signingString = ActivityPubSignature.buildSigningString(ActivityPubSignature.headerNames(fields)) { name ->
            when (name) {
                "(request-target)" -> "post /ap/channels/x/inbox"
                else -> headers[name]
            }
        }!!
        assertTrue(ActivityPubSignature.verify(pem, signingString, fields.getValue("signature")), "对端应能验过该签名")
    }

    @Test
    fun `redirect and 2xx count as success while 4xx and 5xx do not`() = runBlocking {
        assertTrue(sender(200).deliver(pending()))
        assertTrue(sender(302).deliver(pending()))
        assertFalse(sender(404).deliver(pending()))
        assertFalse(sender(500).deliver(pending()))
    }

    @Test
    fun `non https or unparsable uri fails without posting`() = runBlocking {
        var posted = false
        val s = ActivityPubHttpSender(
            keyId = "k",
            privateKey = { pair.private },
            hostFor = { null },
            dateHeader = { "d" },
            post = { _, _, _ -> posted = true; 202 },
        )
        assertFalse(s.deliver(pending("http://b.test/inbox")), "非 https 必须拒绝")
        assertFalse(s.deliver(pending("https://b.test/inbox")), "hostFor 返回 null 视为不可投递")
        assertFalse(posted)
    }

    @Test
    fun `transport exception is a failure not a crash`() = runBlocking {
        val s = ActivityPubHttpSender(
            keyId = "k",
            privateKey = { pair.private },
            hostFor = { "b.test" },
            dateHeader = { "d" },
            post = { _, _, _ -> error("connection reset") },
        )
        assertFalse(s.deliver(pending()))
    }
}
