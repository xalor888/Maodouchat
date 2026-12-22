package com.maodouchat.server.bot

import com.maodouchat.server.plugins.WebAppInitData
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebAppInitDataTest {

    private val secret = "unit-test-jwt-secret-0123456789abcdef"
    private val baseNow = 1_700_000_000_000L

    @Test
    fun `issue and verify round trip without chatId`() {
        val issued = WebAppInitData.issue(
            botId = "bot_alpha",
            userId = "u_1001",
            nowMs = baseNow,
            secret = secret,
        )
        val parts = issued.initData.split('.')
        assertEquals(2, parts.size)
        assertTrue(issued.payload.nonce.isNotBlank())
        assertEquals(baseNow, issued.payload.iat)
        assertEquals(baseNow + WebAppInitData.DEFAULT_TTL_MS, issued.payload.exp)
        assertNull(issued.payload.chatId)

        val decodedJson = String(Base64.getUrlDecoder().decode(parts[0]), Charsets.UTF_8)
        assertFalse("\"chatId\"" in decodedJson, "chatId should be omitted when null: $decodedJson")

        val result = WebAppInitData.verify(
            initData = issued.initData,
            expectedBotId = "bot_alpha",
            nowMs = baseNow + 1_000L,
            secret = secret,
        )
        val valid = assertIs<WebAppInitData.VerifyResult.Valid>(result)
        assertEquals(issued.payload, valid.payload)
    }

    @Test
    fun `chatId is preserved across issue and verify`() {
        val issued = WebAppInitData.issue(
            botId = "bot_chat",
            userId = "u_2002",
            chatId = "c_group_42",
            nowMs = baseNow,
            secret = secret,
        )
        val result = WebAppInitData.verify(
            initData = issued.initData,
            expectedBotId = "bot_chat",
            nowMs = baseNow,
            secret = secret,
        )
        val valid = assertIs<WebAppInitData.VerifyResult.Valid>(result)
        assertEquals("c_group_42", valid.payload.chatId)
        assertEquals("u_2002", valid.payload.userId)
        assertEquals("bot_chat", valid.payload.botId)
    }

    @Test
    fun `tampered payload fails verification`() {
        val issued = WebAppInitData.issue(
            botId = "bot_alpha",
            userId = "u_1001",
            chatId = "c_1",
            nowMs = baseNow,
            secret = secret,
        )
        val (payloadB64, sigB64) = issued.initData.split('.')
        val originalJson = String(Base64.getUrlDecoder().decode(payloadB64), Charsets.UTF_8)
        val tamperedJson = originalJson.replace("u_1001", "u_9999")
        val tamperedPayloadB64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(tamperedJson.toByteArray(Charsets.UTF_8))

        val result = WebAppInitData.verify(
            initData = "$tamperedPayloadB64.$sigB64",
            expectedBotId = "bot_alpha",
            nowMs = baseNow,
            secret = secret,
        )
        assertEquals(WebAppInitData.VerifyResult.Invalid, result)
    }

    @Test
    fun `tampered signature wrong secret and missing domain prefix fail verification`() {
        val issued = WebAppInitData.issue(
            botId = "bot_alpha",
            userId = "u_1001",
            nowMs = baseNow,
            secret = secret,
        )
        val (payloadB64, sigB64) = issued.initData.split('.')
        val flippedLast = if (sigB64.last() == 'A') 'B' else 'A'
        val tamperedSig = sigB64.dropLast(1) + flippedLast

        assertEquals(
            WebAppInitData.VerifyResult.Invalid,
            WebAppInitData.verify("$payloadB64.$tamperedSig", "bot_alpha", baseNow, secret),
        )
        assertEquals(
            WebAppInitData.VerifyResult.Invalid,
            WebAppInitData.verify(issued.initData, "bot_alpha", baseNow, "different-secret-0123456789abcdef"),
        )

        // Domain separation: raw HMAC-SHA256(secret, payloadB64) without "webapp-init:" prefix must be rejected.
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val rawSigB64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(mac.doFinal(payloadB64.toByteArray(Charsets.UTF_8)))
        assertEquals(
            WebAppInitData.VerifyResult.Invalid,
            WebAppInitData.verify("$payloadB64.$rawSigB64", "bot_alpha", baseNow, secret),
        )
    }

    @Test
    fun `expiration boundary is enforced with injected clock`() {
        var now = baseNow
        val issued = WebAppInitData.issue(
            botId = "bot_ttl",
            userId = "u_1001",
            ttlMs = 60_000L,
            nowMs = now,
            secret = secret,
        )
        now = baseNow + 59_999L
        assertIs<WebAppInitData.VerifyResult.Valid>(
            WebAppInitData.verify(issued.initData, "bot_ttl", now, secret),
        )
        now = baseNow + 60_000L
        assertEquals(
            WebAppInitData.VerifyResult.Expired,
            WebAppInitData.verify(issued.initData, "bot_ttl", now, secret),
        )
        now = baseNow + 120_000L
        assertEquals(
            WebAppInitData.VerifyResult.Expired,
            WebAppInitData.verify(issued.initData, "bot_ttl", now, secret),
        )
    }

    @Test
    fun `botId mismatch returns BotMismatch`() {
        val issued = WebAppInitData.issue(
            botId = "bot_owner",
            userId = "u_1001",
            nowMs = baseNow,
            secret = secret,
        )
        assertEquals(
            WebAppInitData.VerifyResult.BotMismatch,
            WebAppInitData.verify(issued.initData, expectedBotId = "bot_other", nowMs = baseNow, secret = secret),
        )
    }

    @Test
    fun `non-canonical base64url and malformed inputs fail verification`() {
        val issued = WebAppInitData.issue(
            botId = "bot_alpha",
            userId = "u_1001",
            nowMs = baseNow,
            secret = secret,
        )
        val (payloadB64, sigB64) = issued.initData.split('.')

        // 32-byte HMAC-SHA256 in unpadded base64url has 43 chars (1 unused padding bit pair in the last char).
        // Mutating the unused trailing bits produces a different string that decodes to the same bytes.
        val sigBytes = Base64.getUrlDecoder().decode(sigB64)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val canonicalLastIdx = alphabet.indexOf(sigB64.last())
        val nonCanonicalLast = alphabet[canonicalLastIdx xor 1]
        val nonCanonicalSig = sigB64.dropLast(1) + nonCanonicalLast
        assertEquals(sigBytes.toList(), Base64.getUrlDecoder().decode(nonCanonicalSig).toList())

        // Explicitly construct standard Base64 (with '+' and '/') inputs so the check is deterministic.
        val stdPayloadWithPlus = "eyJib3RJZCI6ImJvdF9hIiwidXNlcklkIjoidV8xIn0+"
        val stdSigWithSlash = sigB64.dropLast(1) + "/"

        val badInputs = listOf(
            "",
            payloadB64,
            "$payloadB64.$sigB64.extra",
            ".$sigB64",
            "$payloadB64.",
            "$payloadB64==.$sigB64",
            "$payloadB64.$sigB64=",
            "$payloadB64.$sigB64 ",
            " $payloadB64.$sigB64",
            "$payloadB64.$nonCanonicalSig",
            "$stdPayloadWithPlus.$sigB64",
            "$payloadB64.$stdSigWithSlash",
        )
        badInputs.forEach { bad ->
            assertEquals(
                WebAppInitData.VerifyResult.Invalid,
                WebAppInitData.verify(bad, "bot_alpha", baseNow, secret),
                "expected Invalid for input: '$bad'",
            )
        }
    }

    @Test
    fun `blank secret is rejected`() {
        assertFailsWith<IllegalStateException> {
            WebAppInitData.issue(botId = "bot_a", userId = "u_1", nowMs = baseNow, secret = "")
        }
        val issued = WebAppInitData.issue(botId = "bot_a", userId = "u_1", nowMs = baseNow, secret = secret)
        assertEquals(
            WebAppInitData.VerifyResult.Invalid,
            WebAppInitData.verify(issued.initData, "bot_a", baseNow, secret = "   "),
        )
    }
}
