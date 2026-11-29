package com.maodouchat.perf

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * fuzz 240：图片内存策略的采样倍率与解码缓存判定。
 * 采样倍率的 oracle 是闭式 2^m（Long 运算，避开生产 Int 溢出那一侧）。
 */
class ImageMemoryPolicyFuzzTest {

    // sample = 2^m，m 取满足 longest >= 2048 * 2^m 的最大值；longest <= 2048 时为 1。
    private fun sampleSizeOracle240(width: Int, height: Int): Int {
        val longest = maxOf(width, height)
        if (longest <= ImageMemoryPolicy.MAX_DECODE_DIMENSION) return 1
        var s = 1L
        while (longest >= ImageMemoryPolicy.MAX_DECODE_DIMENSION.toLong() * s * 2) {
            s *= 2
        }
        return s.toInt()
    }

    @Test
    fun randomSampleSizesMatchClosedForm() {
        val r = Random(240201)
        val edges = listOf(
            0, 1, -1, -2048, 2047, 2048, 2049, 4095, 4096, 4097,
            8191, 8192, 16384, 100000, Int.MAX_VALUE, Int.MIN_VALUE,
        )
        repeat(400) {
            val w = if (r.nextInt(3) == 0) edges[r.nextInt(edges.size)] else r.nextInt(-5000, 20001)
            val h = if (r.nextInt(3) == 0) edges[r.nextInt(edges.size)] else r.nextInt(-5000, 20001)
            assertEquals(sampleSizeOracle240(w, h), ImageMemoryPolicy.targetSampleSize(w, h), "($w, $h)")
        }
    }

    @Test
    fun randomCacheDecisionsMatchBounds() {
        val r = Random(240202)
        repeat(300) {
            val w = r.nextInt(-100, 5001)
            val h = r.nextInt(-100, 5001)
            assertEquals(
                w <= ImageMemoryPolicy.MAX_DECODE_DIMENSION && h <= ImageMemoryPolicy.MAX_DECODE_DIMENSION,
                ImageMemoryPolicy.canCacheDecoded(w, h),
                "($w, $h)",
            )
        }
    }

    @Test
    fun pinnedSampleSizeBoundaries() {
        val cases = listOf(
            Triple(0, 0, 1),
            Triple(1, 1, 1),
            Triple(2048, 2048, 1),
            Triple(2049, 100, 1),
            Triple(4095, 100, 1),
            Triple(4096, 100, 2),
            Triple(4097, 100, 2),
            Triple(8191, 100, 2),
            Triple(8192, 100, 4),
            Triple(100, 8192, 4),
            Triple(16383, 100, 4),
            Triple(16384, 100, 8),
            Triple(100000, 100, 32),
            Triple(1048576, 100, 512),
            Triple(Int.MAX_VALUE, 100, 524288),
            Triple(100, Int.MAX_VALUE, 524288),
            Triple(Int.MIN_VALUE, 100, 1),
            Triple(-1, -1, 1),
        )
        for ((w, h, expected) in cases) {
            assertEquals(expected, ImageMemoryPolicy.targetSampleSize(w, h), "($w, $h)")
            assertEquals(expected, sampleSizeOracle240(w, h), "oracle ($w, $h)")
        }
    }

    @Test
    fun pinnedBudgetConstants() {
        assertEquals(2048, ImageMemoryPolicy.MAX_DECODE_DIMENSION)
        assertEquals(201326592L, ImageMemoryPolicy.LOW_MEMORY_HEAP_THRESHOLD_BYTES)
        assertEquals<Double>(0.20, ImageMemoryPolicy.MEMORY_CACHE_PERCENT_NORMAL)
        assertEquals<Double>(0.15, ImageMemoryPolicy.MEMORY_CACHE_PERCENT_LOW)
        assertEquals(104857600L, ImageMemoryPolicy.DISK_CACHE_BYTES)
        assertEquals(16777216, ImageMemoryPolicy.maxDecodedByteSize)
        assertTrue(ImageMemoryPolicy.canCacheDecoded(2048, 2048))
        assertFalse(ImageMemoryPolicy.canCacheDecoded(2049, 2048))
        assertFalse(ImageMemoryPolicy.canCacheDecoded(2048, 2049))
        // 只判上限：负宽高也通过。
        assertTrue(ImageMemoryPolicy.canCacheDecoded(-1, 100))
        assertTrue(ImageMemoryPolicy.canCacheDecoded(0, 0))
    }
}
