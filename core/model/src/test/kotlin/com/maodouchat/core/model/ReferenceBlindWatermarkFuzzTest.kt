// Fuzz / random-oracle tests for ReferenceBlindWatermark (checklist line 931,
// 236th block). Test-only, zero production changes. The oracle here is the
// round-trip identity itself: extract(embed(image, payload)) must equal the
// payload, for random payloads, sizes and passwords. Edge cases (empty /
// over-capacity / bad bit counts / size mismatch) are pinned from the
// production guards. Image synthesis reuses the pinned test's recipe
// (smooth gradient + noise, like a real photo's frequency structure).
package com.maodouchat.core.model

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun synthImage236(w: Int, h: Int, seed: Long): IntArray {
    val rng = java.util.Random(seed)
    val pixels = IntArray(w * h)
    for (i in pixels.indices) {
        val x = i % w
        val y = i / w
        val r = (128 + 100 * kotlin.math.sin(x / 17.0) * kotlin.math.cos(y / 23.0) + rng.nextInt(24) - 12)
            .toInt().coerceIn(0, 255)
        val g = (128 + 100 * kotlin.math.cos(x / 29.0) * kotlin.math.sin(y / 19.0) + rng.nextInt(24) - 12)
            .toInt().coerceIn(0, 255)
        val b = (128 + 80 * kotlin.math.sin((x + y) / 31.0) + rng.nextInt(24) - 12)
            .toInt().coerceIn(0, 255)
        pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return pixels
}

private fun meanAbsDelta236(a: IntArray, b: IntArray): Double {
    var sum = 0.0
    for (i in a.indices) {
        val dr = abs(((a[i] shr 16) and 0xFF) - ((b[i] shr 16) and 0xFF))
        val dg = abs(((a[i] shr 8) and 0xFF) - ((b[i] shr 8) and 0xFF))
        val db = abs((a[i] and 0xFF) - (b[i] and 0xFF))
        sum += maxOf(dr, dg, db)
    }
    return sum / a.size
}

class ReferenceBlindWatermarkFuzzTest {

    @Test
    fun randomPayloadsRoundTripAt128() {
        val r = Random(236101)
        repeat(4) { iter ->
            // 128x128 -> blockNum 256; keep payloads <= 8 bytes (64 bits) so
            // every bit is averaged over >= 12 soft samples.
            val payload = r.nextBytes(r.nextInt(1, 9))
            val pwWm = r.nextLong()
            val pwImg = r.nextLong()
            val src = synthImage236(128, 128, 236100L + iter)
            val before = src.copyOf()
            val embedded = ReferenceBlindWatermark.embedPixels(src, 128, 128, payload, pwWm, pwImg)
            assertContentEquals(before, src, "embed must not mutate its input")
            assertFalse(embedded.contentEquals(src), "embed must change pixels")
            assertTrue(meanAbsDelta236(src, embedded) < 10.0, "watermark must stay subtle")
            val extracted = ReferenceBlindWatermark.extractPayload(embedded, 128, 128, payload.size * 8, pwWm, pwImg)
            assertNotNull(extracted, "round-trip must succeed (iter=$iter, ${payload.size} bytes)")
            assertContentEquals(payload, extracted)
        }
    }

    @Test
    fun randomPayloadsRoundTripAt256() {
        val r = Random(236102)
        repeat(2) { iter ->
            // 256x256 -> blockNum 1024; payloads <= 16 bytes (128 bits).
            val payload = r.nextBytes(r.nextInt(1, 17))
            val pwWm = r.nextLong()
            val pwImg = r.nextLong()
            val src = synthImage236(256, 256, 236200L + iter)
            val embedded = ReferenceBlindWatermark.embedPixels(src, 256, 256, payload, pwWm, pwImg)
            val extracted = ReferenceBlindWatermark.extractPayload(embedded, 256, 256, payload.size * 8, pwWm, pwImg)
            assertNotNull(extracted, "round-trip must succeed (iter=$iter, ${payload.size} bytes)")
            assertContentEquals(payload, extracted)
        }
    }

    @Test
    fun wrongPasswordDoesNotRecoverPayload() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val src = synthImage236(256, 256, 236300L)
        val embedded = ReferenceBlindWatermark.embedPixels(src, 256, 256, payload, 11L, 22L)
        // Correct passwords still recover (sanity for the wrong-password legs).
        val correct = ReferenceBlindWatermark.extractPayload(embedded, 256, 256, payload.size * 8, 11L, 22L)
        assertNotNull(correct, "correct passwords must recover the payload")
        assertContentEquals(payload, correct)
        // Wrong shuffle password: bits come back permuted (or the confidence
        // gate rejects the image); either way the payload must not recover.
        val wrongWm = ReferenceBlindWatermark.extractPayload(embedded, 256, 256, payload.size * 8, 33L, 22L)
        assertTrue(wrongWm == null || !wrongWm.contentEquals(payload), "wrong passwordWm must not recover payload")
        // passwordImg only shuffles coefficients inside a block; singular
        // values don't care about the order, so a wrong one still recovers.
    }

    @Test
    fun edgeCases() {
        val src = synthImage236(128, 128, 236400L)
        // Empty payload: a copy of the input, unchanged.
        val emptyOut = ReferenceBlindWatermark.embedPixels(src, 128, 128, byteArrayOf())
        assertContentEquals(src, emptyOut)
        assertFalse(emptyOut === src, "empty payload must return a copy, not the same array")
        // Over capacity: 64x64 -> blockNum 64; a 16-byte payload needs 128 bits.
        val small = synthImage236(64, 64, 236401L)
        val bigPayload = ByteArray(16) { it.toByte() }
        assertContentEquals(small, ReferenceBlindWatermark.embedPixels(small, 64, 64, bigPayload))
        // Extract bit-count guards: zero, negative and non-multiples of 8.
        assertNull(ReferenceBlindWatermark.extractPayload(src, 128, 128, 0))
        assertNull(ReferenceBlindWatermark.extractPayload(src, 128, 128, 7))
        assertNull(ReferenceBlindWatermark.extractPayload(src, 128, 128, -8))
        // Too-small image for the requested bit count: 32x32 -> blockNum 16.
        assertNull(ReferenceBlindWatermark.extractPayload(small, 64, 64, 64))
        assertNull(ReferenceBlindWatermark.extractPayload(synthImage236(32, 32, 236402L), 32, 32, 48))
        // Size mismatch is a programming error, not a silent null.
        assertFailsWith<IllegalArgumentException> {
            ReferenceBlindWatermark.embedPixels(IntArray(10), 4, 4, byteArrayOf(1))
        }
        assertFailsWith<IllegalArgumentException> {
            ReferenceBlindWatermark.extractPayload(IntArray(10), 4, 4, 8)
        }
        // Clean images must not yield a false positive (two fresh seeds).
        assertNull(ReferenceBlindWatermark.extractPayload(synthImage236(128, 128, 236403L), 128, 128, 48))
        assertNull(ReferenceBlindWatermark.extractPayload(synthImage236(128, 128, 236404L), 128, 128, 48))
        // The exact capacity boundary: 128x128 -> blockNum 256, so a payload
        // needs strictly fewer than 256 bits; 31 bytes (248 bits) is the max.
        val maxPayload = ByteArray(31) { (it * 7).toByte() }
        val embedded = ReferenceBlindWatermark.embedPixels(src, 128, 128, maxPayload)
        val maxExtracted = ReferenceBlindWatermark.extractPayload(embedded, 128, 128, 248)
        assertNotNull(maxExtracted, "31-byte payload must round-trip at 128x128")
        assertContentEquals(maxPayload, maxExtracted)
    }
}
