package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubSignature
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.NamedParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** B1 第一片：ActivityPub 入站 HTTP Signature 的解析与 Ed25519 验签。 */
class ActivityPubSignatureTest {

    private fun keyPair() = KeyPairGenerator.getInstance("Ed25519")
        .apply { initialize(NamedParameterSpec.ED25519) }
        .generateKeyPair()

    private fun sign(privateKey: java.security.PrivateKey, signingString: String): String {
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(privateKey)
        signer.update(signingString.toByteArray())
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    @Test
    fun `parses cavage style header with defaults`() {
        val fields = assertNotNull(
            ActivityPubSignature.parseHeader("""keyId="https://a/ap#main-key",signature="abc=""""),
        )
        assertEquals("https://a/ap#main-key", fields["keyId"])
        assertEquals(listOf("(request-target)", "host", "date"), ActivityPubSignature.headerNames(fields))
    }

    @Test
    fun `rejects malformed or incomplete headers`() {
        assertNull(ActivityPubSignature.parseHeader(null))
        assertNull(ActivityPubSignature.parseHeader(""))
        assertNull(ActivityPubSignature.parseHeader("""keyId="x""""))
        assertNull(ActivityPubSignature.parseHeader("""signature="abc""""), "缺 keyId 必须拒绝")
        assertNull(ActivityPubSignature.parseHeader("""keyId="x",signature="abc"""), "引号未闭合必须拒绝")
        assertNotNull(ActivityPubSignature.parseHeader("""keyId="x",signature="abc""""), "全字段合法的头应被接受")
    }

    @Test
    fun `builds signing string in declared order and fails when a header is missing`() {
        val names = listOf("(request-target)", "host", "date")
        val values = mapOf(
            "(request-target)" to "post /ap/channels/x/inbox",
            "host" to "example.test",
            "date" to "Tue, 23 Dec 2026 19:00:00 GMT",
        )
        val signingString = assertNotNull(ActivityPubSignature.buildSigningString(names) { values[it] })
        assertEquals(
            "(request-target): post /ap/channels/x/inbox\nhost: example.test\ndate: Tue, 23 Dec 2026 19:00:00 GMT",
            signingString,
        )
        assertNull(ActivityPubSignature.buildSigningString(names) { if (it == "date") null else values[it] })
    }

    @Test
    fun `verifies a real ed25519 signature over the signing string`() {
        val pair = keyPair()
        val signingString = "(request-target): post /inbox\nhost: a.test\ndate: now"
        val signature = sign(pair.private, signingString)

        assertTrue(ActivityPubSignature.verify(Base64.getEncoder().encodeToString(pair.public.encoded), signingString, signature))
    }

    @Test
    fun `rejects tampered signing string signature and wrong key`() {
        val pair = keyPair()
        val other = keyPair()
        val signingString = "(request-target): post /inbox\nhost: a.test"
        val signature = sign(pair.private, signingString)

        assertFalse(ActivityPubSignature.verify(Base64.getEncoder().encodeToString(pair.public.encoded), signingString + "x", signature))
        assertFalse(ActivityPubSignature.verify(Base64.getEncoder().encodeToString(other.public.encoded), signingString, signature))
        assertFalse(ActivityPubSignature.verify("not-base64", signingString, signature))
        assertFalse(ActivityPubSignature.verify(Base64.getEncoder().encodeToString(pair.public.encoded), signingString, "AAAA"))
    }

    @Test
    fun `accepts pem wrapped public key`() {
        val pair = keyPair()
        val signingString = "host: a.test"
        val signature = sign(pair.private, signingString)
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getEncoder().encodeToString(pair.public.encoded).chunked(64).joinToString("\n") +
            "\n-----END PUBLIC KEY-----"

        assertTrue(ActivityPubSignature.verify(pem, signingString, signature))
    }

    @Test
    fun `digest check accepts a correct sha256 header and rejects tampered body`() {
        val body = """{"type":"Follow"}""".toByteArray()
        val digest = "SHA-256=" + Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(body),
        )

        assertTrue(ActivityPubSignature.verifyDigest(body, digest))
        assertTrue(ActivityPubSignature.verifyDigest(body, "sha-256=$digest".substringAfter('=')))
        assertFalse(ActivityPubSignature.verifyDigest("""{"type":"Undo"}""".toByteArray(), digest), "body 被改必须失败")
    }

    @Test
    fun `digest check fails closed on missing unsupported or malformed headers`() {
        val body = "x".toByteArray()
        assertFalse(ActivityPubSignature.verifyDigest(body, null))
        assertFalse(ActivityPubSignature.verifyDigest(body, ""))
        assertFalse(ActivityPubSignature.verifyDigest(body, "MD5=abc"))
        assertFalse(ActivityPubSignature.verifyDigest(body, "SHA-256=not-base64!"))
        assertFalse(ActivityPubSignature.verifyDigest(body, "SHA-256=" + Base64.getEncoder().encodeToString(ByteArray(8))))
    }

    @Test
    fun `clock skew accepts recent dates and rejects stale or unparsable ones`() {
        val now = java.time.Instant.parse("2026-12-23T12:00:00Z")
        val formatter = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
        fun at(offsetSeconds: Long): String =
            formatter.format(java.time.ZonedDateTime.ofInstant(now.plusSeconds(offsetSeconds), java.time.ZoneOffset.UTC))

        assertTrue(ActivityPubSignature.isClockSkewAcceptable(at(0), now.toEpochMilli()))
        assertTrue(ActivityPubSignature.isClockSkewAcceptable(at(299), now.toEpochMilli()))
        assertFalse(ActivityPubSignature.isClockSkewAcceptable(at(301), now.toEpochMilli()))
        assertFalse(ActivityPubSignature.isClockSkewAcceptable(at(-301), now.toEpochMilli()))
        assertFalse(ActivityPubSignature.isClockSkewAcceptable("not a date", now.toEpochMilli()))
        assertFalse(ActivityPubSignature.isClockSkewAcceptable(null, now.toEpochMilli()))
    }
}
