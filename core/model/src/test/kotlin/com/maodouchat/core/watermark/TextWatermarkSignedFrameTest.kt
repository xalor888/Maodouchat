package com.maodouchat.core.watermark

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextWatermarkSignedFrameTest {

    private fun signature(): ByteArray {
        val keyPair = WatermarkSignature.generateKeyPair()
        return assertNotNull(WatermarkSignature.sign(keyPair.private, "payload".toByteArray()))
    }

    @Test
    fun `round trips without public key and keeps kid and signature bytes`() {
        val sig = signature()
        val frame = assertNotNull(TextWatermarkSignedFrame.encode("w1-1a2b3c4d", sig))
        val parsed = assertNotNull(TextWatermarkSignedFrame.extract("hello$frame world"))

        assertEquals("w1-1a2b3c4d", parsed.kid)
        assertTrue(parsed.signature.contentEquals(sig))
        assertNull(parsed.publicKeyDer)
    }

    @Test
    fun `round trips with public key and signature verifies against it`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val signed = "payload".toByteArray()
        val sig = assertNotNull(WatermarkSignature.sign(keyPair.private, signed))
        val frame = assertNotNull(
            TextWatermarkSignedFrame.encode("w1-deadbeef", sig, keyPair.public.encoded),
        )
        val parsed = assertNotNull(TextWatermarkSignedFrame.extract(frame))

        val publicKey = assertNotNull(parsed.publicKeyDer)
        assertTrue(publicKey.contentEquals(keyPair.public.encoded))
        assertTrue(WatermarkSignature.verify(publicKey, signed, parsed.signature))
    }

    @Test
    fun `encode rejects illegal kid oversized signature and oversized public key`() {
        val sig = signature()
        assertNull(TextWatermarkSignedFrame.encode("", sig))
        assertNull(TextWatermarkSignedFrame.encode("W1-UPPER", sig))
        assertNull(TextWatermarkSignedFrame.encode("w1-ok", ByteArray(WatermarkSignature.MAX_SIGNATURE_BYTES + 1)))
        assertNull(TextWatermarkSignedFrame.encode("w1-ok", sig, ByteArray(WatermarkSignature.MAX_PUBLIC_KEY_BYTES + 1) { 0x30 }))
        assertNull(TextWatermarkSignedFrame.encode("w1-ok", sig, ByteArray(0)))
    }

    @Test
    fun `extract returns null for truncated or corrupted frames`() {
        val sig = signature()
        val frame = assertNotNull(TextWatermarkSignedFrame.encode("w1-ok", sig))
        val truncated = frame.substring(0, frame.length - 4)

        assertNull(TextWatermarkSignedFrame.extract(truncated))
        assertNull(TextWatermarkSignedFrame.extract("plain text only"))
        assertNull(TextWatermarkSignedFrame.extract(frame.replace('\u200B', 'x')))
    }

    @Test
    fun `strip removes only sw frames and keeps other watermarks and text`() {
        val sig = signature()
        val sw = assertNotNull(TextWatermarkSignedFrame.encode("w1-ok", sig))
        val kw = assertNotNull(TextWatermarkKeyDistribution.encode("w1-ok", ByteArray(32) { 7 }))

        val text = "正文$sw$kw"
        val stripped = TextWatermarkSignedFrame.strip(text)

        assertEquals("正文$kw", stripped)
        assertNull(TextWatermarkSignedFrame.extract(stripped))
        assertNotNull(TextWatermarkKeyDistribution.extract(stripped))
    }

    @Test
    fun `strip keeps ordinary text wrapped by look-alike sentinels`() {
        val text = "${TextWatermarkSignedFrame.START_SENTINEL}普通文字${TextWatermarkSignedFrame.END_SENTINEL}"
        assertEquals(text, TextWatermarkSignedFrame.strip(text))
    }

    @Test
    fun `sentinels do not collide with existing watermark frames`() {
        val others = listOf(
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
            TextWatermarkFormat.TOKEN_START,
            TextWatermarkFormat.TOKEN_END,
            TextWatermarkKeyDistribution.START_SENTINEL,
            TextWatermarkKeyDistribution.END_SENTINEL,
        )
        for (sentinel in listOf(TextWatermarkSignedFrame.START_SENTINEL, TextWatermarkSignedFrame.END_SENTINEL)) {
            assertFalse(sentinel in others, "sentinel $sentinel 与既有帧冲突")
            for (other in others) {
                assertFalse(other.contains(sentinel) || sentinel.contains(other), "$sentinel 与 $other 互为子串")
            }
        }
        assertFalse(TextWatermarkSignedFrame.START_SENTINEL == TextWatermarkSignedFrame.END_SENTINEL)
        // 仅用 U+2060/U+200D 的三字符组合已被 mw/1、模式 B、kw/1 占满，本帧必须引入 U+2061
        assertTrue(TextWatermarkSignedFrame.START_SENTINEL.contains('\u2061'))
        assertTrue(TextWatermarkSignedFrame.END_SENTINEL.contains('\u2061'))
    }

    @Test
    fun `extract returns the first valid frame when several are present`() {
        val sigA = signature()
        val sigB = signature()
        val frameA = assertNotNull(TextWatermarkSignedFrame.encode("w1-aaaa", sigA))
        val frameB = assertNotNull(TextWatermarkSignedFrame.encode("w1-bbbb", sigB))

        val parsed = assertNotNull(TextWatermarkSignedFrame.extract("$frameA$frameB"))
        assertEquals("w1-aaaa", parsed.kid)
        assertTrue(parsed.signature.contentEquals(sigA))
    }
}
