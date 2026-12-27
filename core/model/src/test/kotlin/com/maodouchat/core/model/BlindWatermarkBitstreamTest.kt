package com.maodouchat.core.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BlindWatermarkBitstreamTest {

    @Test
    fun bytesToBitsAndBitsToBytesRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x0A, 0x5A, 0x7F, 0xFF.toByte())
        val bits = BlindWatermarkBitstream.bytesToBits(bytes)
        assertEquals(bytes.size * 8, bits.size)
        assertContentEquals(bytes, BlindWatermarkBitstream.bitsToBytes(bits))
    }

    @Test
    fun bitsToBytesRejectsNonByteAlignedLength() {
        assertFailsWith<IllegalArgumentException> {
            BlindWatermarkBitstream.bitsToBytes(booleanArrayOf(true, false, true))
        }
    }

    @Test
    fun indexShuffleAndShuffleBitsAreDeterministicPermutations() {
        val first = BlindWatermarkBitstream.indexShuffle(12, seed = 42L)
        val second = BlindWatermarkBitstream.indexShuffle(12, seed = 42L)
        assertContentEquals(first, second)
        assertEquals((0 until 12).toSet(), first.toSet())

        val bits = BooleanArray(12) { it % 3 == 0 }
        val shuffled = BlindWatermarkBitstream.shuffleBits(bits, seed = 42L)
        assertEquals(bits.count { it }, shuffled.count { it })
        assertContentEquals(shuffled, BooleanArray(12) { bits[first[it]] })
    }

    @Test
    fun oneDimKmeansHandlesEmptyConstantAndBimodalInputs() {
        val (emptyLabels, emptyCenters) = BlindWatermarkBitstream.oneDimKmeans(doubleArrayOf())
        assertEquals(0, emptyLabels.size)
        assertEquals(0, emptyCenters.size)

        val (lowLabels, lowCenters) = BlindWatermarkBitstream.oneDimKmeans(doubleArrayOf(0.2, 0.2, 0.2))
        assertTrue(lowLabels.none { it })
        assertEquals(0.2, lowCenters[0], 1e-9)

        val (highLabels, _) = BlindWatermarkBitstream.oneDimKmeans(doubleArrayOf(0.8, 0.8))
        assertTrue(highLabels.all { it })

        val (labels, centers) = BlindWatermarkBitstream.oneDimKmeans(doubleArrayOf(0.05, 0.1, 0.9, 0.95))
        assertContentEquals(booleanArrayOf(false, false, true, true), labels)
        assertEquals(0.075, centers[0], 1e-6)
        assertEquals(0.925, centers[1], 1e-6)
    }
}
