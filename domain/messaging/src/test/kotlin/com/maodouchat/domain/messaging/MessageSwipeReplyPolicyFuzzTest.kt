package com.maodouchat.domain.messaging

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// ---------- oracle ----------

// 进度：独立手写钳制（不用 coerceIn），NaN 比较恒为 false、原样透传，
// 与生产侧 coerceIn 的 NaN 行为一致；比对用 toBits，-0.0 与 NaN 也有确定编码。
private fun prog214b(offset: Float, threshold: Float): Float {
    val p = abs(offset) / threshold
    return if (p < 0f) 0f else if (p > 1f) 1f else p
}

private fun scale214b(offset: Float, threshold: Float): Float =
    if (abs(offset) >= threshold) 1.12f else 0.7f + 0.3f * prog214b(offset, threshold)

private fun visible214b(offset: Float, threshold: Float, eligible: Boolean): Boolean =
    prog214b(offset, threshold) > 0.05f && eligible

private fun clamp214b(offset: Float, max: Float): Float =
    if (offset < -max) -max else if (offset > 0f) 0f else offset

private data class SwipeCase214b(
    val offset: Float,
    val threshold: Float,
    val max: Float,
    val eligible: Boolean,
)

private fun swipeOracle214b(c: SwipeCase214b): String {
    val p = prog214b(c.offset, c.threshold)
    val s = scale214b(c.offset, c.threshold)
    val v = visible214b(c.offset, c.threshold, c.eligible)
    val cl = clamp214b(c.offset, c.max)
    return "P:${p.toBits()};S:${s.toBits()};V:${if (v) 1 else 0};C:${cl.toBits()}"
}

private fun swipeProd214b(c: SwipeCase214b): String {
    val p = MessageSwipeReplyPolicy.replyProgress(c.offset, c.threshold)
    val s = MessageSwipeReplyPolicy.replyIconScale(c.offset, c.threshold)
    val v = MessageSwipeReplyPolicy.isReplyIconVisible(p, c.eligible)
    val cl = MessageSwipeReplyPolicy.clampSwipeOffset(c.offset, c.max)
    return "P:${p.toBits()};S:${s.toBits()};V:${if (v) 1 else 0};C:${cl.toBits()}"
}

private val SWIPE_OFFSETS214b = listOf(
    -1000f, -100f, -52f, -1f, 0f, 1f, 26f, 52f, 100f, 1000f,
    Float.MAX_VALUE, -Float.MAX_VALUE, Float.MIN_VALUE, -Float.MIN_VALUE,
    1e30f, -1e30f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN,
)
private val SWIPE_THRESHOLDS214b = listOf(0f, 0.5f, 1f, 52f, 100f, 1000f, -52f, -1f, Float.NaN)
private val SWIPE_MAXES214b = listOf(0f, -0.0f, 1f, 52f, 200f, Float.NaN)

private fun randomSwipeCase214b(r: Random): SwipeCase214b = SwipeCase214b(
    offset = if (r.nextInt(4) == 0) {
        SWIPE_OFFSETS214b[r.nextInt(SWIPE_OFFSETS214b.size)]
    } else {
        r.nextFloat() * 2000f - 1000f
    },
    threshold = if (r.nextInt(3) == 0) {
        SWIPE_THRESHOLDS214b[r.nextInt(SWIPE_THRESHOLDS214b.size)]
    } else {
        r.nextFloat() * 300f
    },
    // 负 max 会让生产侧 coerceIn 抛 IllegalArgumentException，不进 oracle 比对。
    max = if (r.nextInt(3) == 0) {
        SWIPE_MAXES214b[r.nextInt(SWIPE_MAXES214b.size)]
    } else {
        r.nextFloat() * 300f
    },
    eligible = r.nextBoolean(),
)

private fun boundarySwipeCase214b(r: Random): SwipeCase214b {
    val base = SwipeCase214b(offset = 26f, threshold = 52f, max = 76f, eligible = true)
    return when (r.nextInt(24)) {
        0 -> base.copy(offset = 0f)
        1 -> base.copy(offset = 52f)
        2 -> base.copy(offset = -52f)
        3 -> base.copy(offset = 104f)
        4 -> base.copy(offset = -104f)
        5 -> base.copy(offset = 2.6f)
        6 -> base.copy(offset = 2.59f)
        7 -> base.copy(offset = 2.61f)
        8 -> base.copy(threshold = 0f)
        9 -> base.copy(offset = 0f, threshold = 0f)
        10 -> base.copy(offset = 5f, threshold = 0f)
        11 -> base.copy(offset = -5f, threshold = 0f)
        12 -> base.copy(threshold = -52f)
        13 -> base.copy(threshold = Float.NaN)
        14 -> base.copy(offset = Float.NaN)
        15 -> base.copy(offset = Float.POSITIVE_INFINITY)
        16 -> base.copy(offset = Float.NEGATIVE_INFINITY)
        17 -> base.copy(offset = Float.MAX_VALUE)
        18 -> base.copy(max = 0f)
        19 -> base.copy(max = -0.0f)
        20 -> base.copy(max = Float.NaN)
        21 -> base.copy(offset = -100f, max = 76f)
        22 -> base.copy(offset = -76f, max = 76f)
        else -> base.copy(eligible = false)
    }
}

// ---------- tests ----------

class MessageSwipeReplyPolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(214201)
        repeat(300) {
            val c = randomSwipeCase214b(r)
            assertEquals(swipeOracle214b(c), swipeProd214b(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(214202)
        repeat(200) {
            val c = boundarySwipeCase214b(r)
            assertEquals(swipeOracle214b(c), swipeProd214b(c))
        }
    }

    @Test
    fun pinnedCases() {
        val cases = listOf(
            SwipeCase214b(0f, 52f, 76f, true),
            SwipeCase214b(26f, 52f, 76f, true),
            SwipeCase214b(52f, 52f, 76f, true),
            SwipeCase214b(104f, 52f, 76f, false),
            SwipeCase214b(-104f, 52f, 76f, true),
            SwipeCase214b(0f, 0f, 76f, true),
            SwipeCase214b(5f, 0f, 76f, true),
            SwipeCase214b(-5f, 0f, 76f, true),
            SwipeCase214b(5f, -52f, 76f, true),
            SwipeCase214b(Float.NaN, 52f, 76f, true),
            SwipeCase214b(Float.NaN, Float.NaN, Float.NaN, true),
            SwipeCase214b(Float.POSITIVE_INFINITY, 52f, 76f, true),
            SwipeCase214b(Float.NEGATIVE_INFINITY, 52f, 76f, true),
            SwipeCase214b(Float.MAX_VALUE, 52f, 76f, true),
            SwipeCase214b(-100f, 52f, 76f, true),
            SwipeCase214b(-30f, 52f, 76f, true),
            SwipeCase214b(10f, 52f, 76f, true),
            SwipeCase214b(10f, 52f, Float.NaN, true),
            SwipeCase214b(-5f, 52f, Float.NaN, true),
            SwipeCase214b(0f, 52f, 0f, true),
        )
        for (c in cases) {
            assertEquals(swipeOracle214b(c), swipeProd214b(c))
        }
        // NaN 与非法入参走直接断言，不进字符串 oracle。
        assertTrue(MessageSwipeReplyPolicy.replyProgress(0f, 0f).isNaN())
        assertTrue(MessageSwipeReplyPolicy.replyIconScale(Float.NaN, 52f).isNaN())
        assertFailsWith<IllegalArgumentException> {
            MessageSwipeReplyPolicy.clampSwipeOffset(10f, -5f)
        }
        assertFailsWith<IllegalArgumentException> {
            MessageSwipeReplyPolicy.clampSwipeOffset(-10f, -0.5f)
        }
    }
}
