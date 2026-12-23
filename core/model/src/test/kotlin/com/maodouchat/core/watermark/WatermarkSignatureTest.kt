package com.maodouchat.core.watermark

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatermarkSignatureTest {

    private val payload = """{"id":"sender-1","ts":1700000000000,"kid":"w1-1a2b3c4d"}""".toByteArray()

    @Test
    fun `sign then verify round trips with a freshly generated key pair`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val signature = assertNotNull(WatermarkSignature.sign(keyPair.private, payload))
        assertTrue(signature.size in WatermarkSignature.MIN_SIGNATURE_BYTES..WatermarkSignature.MAX_SIGNATURE_BYTES)
        assertTrue(WatermarkSignature.verify(keyPair.public.encoded, payload, signature))
    }

    @Test
    fun `tampered payload fails verification`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val signature = assertNotNull(WatermarkSignature.sign(keyPair.private, payload))
        val tampered = payload.copyOf().also { it[it.size - 2] = (it[it.size - 2] + 1).toByte() }

        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, tampered, signature))
    }

    @Test
    fun `tampered signature fails verification`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val signature = assertNotNull(WatermarkSignature.sign(keyPair.private, payload))
        val tampered = signature.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }

        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, payload, tampered))
    }

    @Test
    fun `signature from another key pair cannot be verified with this public key`() {
        val mine = WatermarkSignature.generateKeyPair()
        val theirs = WatermarkSignature.generateKeyPair()
        val signature = assertNotNull(WatermarkSignature.sign(theirs.private, payload))

        assertFalse(WatermarkSignature.verify(mine.public.encoded, payload, signature))
    }

    @Test
    fun `oversized and empty inputs are rejected fail closed`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val signature = assertNotNull(WatermarkSignature.sign(keyPair.private, payload))

        val tooLong = ByteArray(WatermarkSignature.MAX_SIGNED_BYTES + 1) { 0x41 }
        val tooBigKey = ByteArray(WatermarkSignature.MAX_PUBLIC_KEY_BYTES + 1) { 0x30 }

        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, ByteArray(0), signature))
        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, tooLong, signature))
        assertFalse(WatermarkSignature.verify(ByteArray(0), payload, signature))
        assertFalse(WatermarkSignature.verify(tooBigKey, payload, signature))
        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, payload, ByteArray(0)))
        assertFalse(WatermarkSignature.verify(keyPair.public.encoded, payload, ByteArray(WatermarkSignature.MAX_SIGNATURE_BYTES + 1) { 0x30 }))
    }

    @Test
    fun `sign rejects empty and oversized data`() {
        val keyPair = WatermarkSignature.generateKeyPair()

        assertNull(WatermarkSignature.sign(keyPair.private, ByteArray(0)))
        assertNull(WatermarkSignature.sign(keyPair.private, ByteArray(WatermarkSignature.MAX_SIGNED_BYTES + 1) { 0x41 }))
    }

    @Test
    fun `key fingerprint is stable and rejects illegal input`() {
        val keyPair = WatermarkSignature.generateKeyPair()
        val first = assertNotNull(WatermarkSignature.keyFingerprint(keyPair.public.encoded))
        val second = assertNotNull(WatermarkSignature.keyFingerprint(keyPair.public.encoded))

        assertEquals(first, second)
        assertEquals(16, first.length)
        assertTrue(first.all { it in "0123456789abcdef" })
        assertNull(WatermarkSignature.keyFingerprint(ByteArray(0)))
        assertNull(WatermarkSignature.keyFingerprint(ByteArray(WatermarkSignature.MAX_PUBLIC_KEY_BYTES + 1) { 0x30 }))
    }
}
