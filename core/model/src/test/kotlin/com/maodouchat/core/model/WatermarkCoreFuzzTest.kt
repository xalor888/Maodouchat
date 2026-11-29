// Fuzz / random-oracle tests for WatermarkCore (checklist line 931, 224th block).
// Test-only, zero production changes. Oracle is hand-written from
// BlindWatermarkPixels.kt: readImage geometry formulas, idxShuffle being an
// argsort permutation of 0..15 per block, extractRaw soft-bit value set
// {(3*wm1+wm2)/4}, and embed->extract round-trip direction/agreement.
// Note: extractRaw reads the coefficients of the image it was read from, so a
// round-trip must embed into one image, take toPixels(), and extract from a
// fresh core over the new pixels (same as ReferenceBlindWatermark does).
package com.maodouchat.core.model

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun synthImage224(w: Int, h: Int, seed: Long): IntArray {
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

private fun geometryOracle224(w: Int, h: Int): Triple<Int, Int, Int> {
    val caH = (h + h % 2) / 2
    val caW = (w + w % 2) / 2
    return Triple(caH, caW, (caH / BlindWatermarkMath.BLOCK) * (caW / BlindWatermarkMath.BLOCK))
}

private fun mean224(xs: DoubleArray): Double = if (xs.isEmpty()) 0.0 else xs.sum() / xs.size

class WatermarkCoreFuzzTest {

    @Test
    fun readImageGeometryMatchesOracle() {
        val r = Random(224301)
        repeat(300) {
            val w = r.nextInt(1, 41)
            val h = r.nextInt(1, 41)
            val img = ArgbImage(IntArray(w * h) { 0xFF000000.toInt() }, w, h)
            val core = WatermarkCore(7L)
            core.readImage(img)
            val (caH, caW, blocks) = geometryOracle224(w, h)
            assertEquals(h, core.imgH, "imgH w=$w h=$h")
            assertEquals(w, core.imgW, "imgW w=$w h=$h")
            assertEquals(caH, core.caH, "caH w=$w h=$h")
            assertEquals(caW, core.caW, "caW w=$w h=$h")
            assertEquals(blocks, core.blockNum, "blockNum w=$w h=$h")
            assertEquals(blocks, core.idxShuffle.size, "idxShuffle size w=$w h=$h")
            for (perm in core.idxShuffle) {
                assertEquals((0 until 16).toList(), perm.sorted(), "idxShuffle must permute 0..15")
            }
        }
    }

    @Test
    fun pinnedGeometry() {
        fun check(w: Int, h: Int, caH: Int, caW: Int, blocks: Int) {
            val img = ArgbImage(IntArray(w * h) { 0xFF7F7F7F.toInt() }, w, h)
            val core = WatermarkCore(1L)
            core.readImage(img)
            assertEquals(caH, core.caH, "caH ${w}x$h")
            assertEquals(caW, core.caW, "caW ${w}x$h")
            assertEquals(blocks, core.blockNum, "blocks ${w}x$h")
        }
        check(1, 1, 1, 1, 0)
        check(2, 2, 1, 1, 0)
        check(7, 7, 4, 4, 1)
        check(8, 8, 4, 4, 1)
        check(15, 13, 7, 8, 2)
        check(16, 16, 8, 8, 4)
        check(64, 64, 32, 32, 64)
    }

    private fun extractAfterEmbed224(w: Int, h: Int, pixels: IntArray, bits: BooleanArray, password: Long): Array<DoubleArray> {
        val img = ArgbImage(pixels.copyOf(), w, h)
        val embed = WatermarkCore(password)
        embed.readImage(img)
        embed.embedCore(bits)
        val img2 = ArgbImage(img.toPixels(), w, h)
        val extract = WatermarkCore(password)
        extract.readImage(img2)
        return extract.extractRaw()
    }

    @Test
    fun extractRawValueSetAndDeterminism() {
        val r = Random(224302)
        val w = 64
        val h = 64
        val src = synthImage224(w, h, 42)
        repeat(20) {
            val bits = BooleanArray(64) { r.nextBoolean() }
            val password = r.nextLong(1, 1000)
            val raw1 = extractAfterEmbed224(w, h, src, bits, password)
            val raw2 = extractAfterEmbed224(w, h, src, bits, password)
            assertEquals(3, raw1.size)
            for (ch in 0 until 3) {
                assertEquals(64, raw1[ch].size)
                for (i in raw1[ch].indices) {
                    val v = raw1[ch][i]
                    assertTrue(v == 0.0 || v == 0.25 || v == 0.75 || v == 1.0, "soft bit must be (3*wm1+wm2)/4, got $v")
                    assertEquals(v, raw2[ch][i], "same seed+image+bits must extract identically")
                }
            }
        }
    }

    @Test
    fun embedExtractMeanDirection() {
        val w = 64
        val h = 64
        val src = synthImage224(w, h, 42)
        val allTrue = BooleanArray(64) { true }
        val allFalse = BooleanArray(64) { false }
        val rawTrue = extractAfterEmbed224(w, h, src, allTrue, 11L)
        val rawFalse = extractAfterEmbed224(w, h, src, allFalse, 11L)
        val meanTrue = rawTrue.flatMap { it.asList() }.average()
        val meanFalse = rawFalse.flatMap { it.asList() }.average()
        assertTrue(meanTrue > 0.5, "all-true embed must pull soft bits above 0.5, got $meanTrue")
        assertTrue(meanFalse < 0.5, "all-false embed must pull soft bits below 0.5, got $meanFalse")
        assertTrue(meanTrue - meanFalse > 0.3, "true/false means must separate, got $meanTrue vs $meanFalse")
    }

    @Test
    fun embedExtractAgreement() {
        val r = Random(224303)
        val w = 64
        val h = 64
        val src = synthImage224(w, h, 42)
        repeat(30) {
            val bits = BooleanArray(64) { r.nextBoolean() }
            val raw = extractAfterEmbed224(w, h, src, bits, r.nextLong(1, 1000))
            // soft > 0.5 ⟺ wm1 == 1 (weight 3 dominates): agreement is decided
            // by s[0] against the D1/2 threshold, margin D1/4 = 9 against
            // sub-unit float round-trip noise, so flips must stay rare.
            for (ch in 0 until 3) {
                var agree = 0
                for (i in bits.indices) if ((raw[ch][i] > 0.5) == bits[i]) agree++
                assertTrue(
                    agree.toDouble() / bits.size >= 0.9,
                    "channel $ch agreement ${agree}/${bits.size} below 0.9"
                )
            }
            var avgAgree = 0
            for (i in bits.indices) {
                val avg = (raw[0][i] + raw[1][i] + raw[2][i]) / 3.0
                if ((avg > 0.5) == bits[i]) avgAgree++
            }
            assertTrue(
                avgAgree.toDouble() / bits.size >= 0.95,
                "channel-averaged agreement $avgAgree/${bits.size} below 0.95"
            )
        }
    }

    @Test
    fun singleBitTilesToAllBlocks() {
        val w = 16
        val h = 16
        val src = synthImage224(w, h, 7)
        val rawTrue = extractAfterEmbed224(w, h, src, booleanArrayOf(true), 3L)
        val rawFalse = extractAfterEmbed224(w, h, src, booleanArrayOf(false), 3L)
        assertTrue(rawTrue.flatMap { it.asList() }.average() > 0.5, "single true bit must tile all blocks")
        assertTrue(rawFalse.flatMap { it.asList() }.average() < 0.5, "single false bit must tile all blocks")
        assertFalse(abs(mean224(rawTrue[0]) - mean224(rawFalse[0])) < 0.3, "tiled bits must separate")
    }
}
