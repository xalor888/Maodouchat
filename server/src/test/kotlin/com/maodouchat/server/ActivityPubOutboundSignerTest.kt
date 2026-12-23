package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubOutboundSigner
import com.maodouchat.server.plugins.ActivityPubSignature
import java.security.KeyPairGenerator
import java.security.spec.NamedParameterSpec
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 出站签名与入站验签必须**互为逆运算**——这是联邦互通的最小前提。 */
class ActivityPubOutboundSignerTest {

    private val pair = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()
    private val pem = "-----BEGIN PUBLIC KEY-----\n" +
        Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
        "\n-----END PUBLIC KEY-----"
    private val keyId = "https://a.test/ap/channels/news#main-key"
    private val body = """{"type":"Follow","actor":"https://a.test/ap/channels/news"}""".toByteArray()

    private fun date(offsetSeconds: Long = 0): String = DateTimeFormatter.RFC_1123_DATE_TIME.format(
        ZonedDateTime.ofInstant(
            java.time.Instant.parse("2026-12-23T12:00:00Z").plusSeconds(offsetSeconds),
            ZoneOffset.UTC,
        ),
    )

    private fun headers(dateHeader: String = date()) = ActivityPubOutboundSigner.buildSignedHeaders(
        method = "POST",
        path = "/ap/channels/news/inbox",
        host = "b.test",
        dateHeader = dateHeader,
        body = body,
        keyId = keyId,
        privateKey = pair.private,
    )

    @Test
    fun `round trip - signed request passes the inbound verifier`() {
        val h = headers()
        val signingString = assertNotNull(
            ActivityPubSignature.buildSigningString(ActivityPubOutboundSigner.SIGNED_HEADERS) { name ->
                when (name) {
                    "(request-target)" -> "post /ap/channels/news/inbox"
                    else -> h[name]
                }
            },
        )
        val fields = assertNotNull(ActivityPubSignature.parseHeader(h["signature"]))
        assertEquals(listOf("(request-target)", "host", "date"), ActivityPubSignature.headerNames(fields))

        assertTrue(ActivityPubSignature.verifyDigest(body, h["digest"]), "Digest 必须匹配正文")
        assertTrue(ActivityPubSignature.verify(pem, signingString, fields.getValue("signature")), "签名必须能验过")
        assertTrue(ActivityPubSignature.isClockSkewAcceptable(h["date"], java.time.Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()))
    }

    @Test
    fun `tampering body or date breaks verification`() {
        val h = headers()
        assertFalse(ActivityPubSignature.verifyDigest("""{"type":"Undo"}""".toByteArray(), h["digest"]))

        val fields = assertNotNull(ActivityPubSignature.parseHeader(h["signature"]))
        val wrongDateSigning = assertNotNull(
            ActivityPubSignature.buildSigningString(listOf("(request-target)", "host", "date")) { name ->
                when (name) {
                    "(request-target)" -> "post /ap/channels/news/inbox"
                    "host" -> "b.test"
                    else -> date(60)
                }
            },
        )
        assertFalse(ActivityPubSignature.verify(pem, wrongDateSigning, fields.getValue("signature")))
    }

    @Test
    fun `invalid arguments are rejected early`() {
        val base = runCatching { ActivityPubOutboundSigner.buildSignedHeaders("POST", "no-slash", "b.test", date(), body, keyId, pair.private) }
        assertTrue(base.isFailure)
        val noHost = runCatching { ActivityPubOutboundSigner.buildSignedHeaders("POST", "/x", "  ", date(), body, keyId, pair.private) }
        assertTrue(noHost.isFailure)
        val noKeyId = runCatching { ActivityPubOutboundSigner.buildSignedHeaders("POST", "/x", "b.test", date(), body, " ", pair.private) }
        assertTrue(noKeyId.isFailure)
    }
}
