// Fuzz / random-oracle tests for VoiceWaveform (checklist line 931,
// 229th block). Test-only, zero production changes. Oracle is hand-written:
// the same LCG over String.hashCode read from the production file, with
// float32 rounding at each step (division rounds before the addition).
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val ID_POOL_229A = arrayOf(
    "", "a", "m1", "msg-1", "msg-2", "MSG-42", "消息1", "😀",
    "a b", "a".repeat(64), "call_123", "0", "é"
)

private fun randomId229a(r: Random): String {
    val n = r.nextInt(0, 25)
    val pool = "abcXYZ019-_ " + "消息é😀"
    return buildString {
        repeat(n) { append(pool[r.nextInt(pool.length)]) }
    }
}

private fun waveHeightsOracle229a(messageId: String): List<Float> {
    var seed = messageId.hashCode().toLong()
    return List(WaveHeights.size) {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        0.25f + ((seed ushr 33) % 76) / 100f
    }
}

class VoiceWaveformFuzzTest {

    @Test
    fun randomHeightsMatchOracle() {
        val r = Random(229101)
        repeat(300) {
            val id = if (r.nextInt(4) == 0) ID_POOL_229A[r.nextInt(ID_POOL_229A.size)]
            else randomId229a(r)
            assertEquals(waveHeightsOracle229a(id), waveHeightsFor(id), id)
        }
    }

    @Test
    fun boundaryHeights() {
        for (id in listOf("", "a", "msg-1", "😀", "x".repeat(200))) {
            val heights = waveHeightsFor(id)
            assertEquals(8, heights.size)
            assertTrue(heights.all { it in 0.25f..1.0f })
            assertEquals(heights, waveHeightsFor(id))
        }
        // Empty id hashes to 0, so its first step is the raw increment.
        assertEquals(0, "".hashCode())
        assertTrue(waveHeightsFor("msg-1") != waveHeightsFor("msg-2"))
    }

    @Test
    fun pinnedWaveHeights() {
        assertEquals(
            listOf(0.3f, 0.7f, 1f, 0.5f, 0.9f, 0.4f, 0.6f, 0.2f),
            WaveHeights
        )
        // Exact float32 bits from the probe (LCG, hash 0 for the empty id).
        assertEquals(
            listOf(
                Float.fromBits(0x3ecccccd), Float.fromBits(0x3ebd70a4),
                Float.fromBits(0x3e851eb8), Float.fromBits(0x3e800000),
                Float.fromBits(0x3e99999a), Float.fromBits(0x3f6147ae),
                Float.fromBits(0x3f63d70a), Float.fromBits(0x3f6b851f)
            ),
            waveHeightsFor("")
        )
        assertEquals(
            listOf(
                Float.fromBits(0x3edc28f6), Float.fromBits(0x3f68f5c3),
                Float.fromBits(0x3f6147ae), Float.fromBits(0x3f570a3d),
                Float.fromBits(0x3f0a3d70), Float.fromBits(0x3f2e147b),
                Float.fromBits(0x3f1eb852), Float.fromBits(0x3f4f5c29)
            ),
            waveHeightsFor("msg-1")
        )
    }

    @Test
    fun distinctIdsGiveDistinctWaves() {
        val r = Random(229102)
        val ids = List(200) { randomId229a(r) }
        val distinctIds = ids.distinct()
        assertTrue(distinctIds.size > 150)
        // Different ids never share a full 8-value wave (76^8 space).
        assertEquals(
            distinctIds.size,
            distinctIds.map { waveHeightsFor(it) }.toSet().size
        )
        assertNotEquals(waveHeightsFor("msg-1"), waveHeightsFor("msg-2"))
    }
}
