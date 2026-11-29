// Fuzz / random-oracle tests for standardAudioConstraints (checklist line 931,
// 237th block). Test-only, zero production changes. Oracle is hand-written:
// the fixed list of three standard WebRTC audio constraint pairs.
package com.maodouchat.domain.calls

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRTCAudioPolicyFuzzTest {

    @Test
    fun pinnedConstraints() {
        assertEquals(
            listOf(
                "echoCancellation" to "true",
                "autoGainControl" to "true",
                "noiseSuppression" to "true"
            ),
            standardAudioConstraints()
        )
    }

    @Test
    fun keysAreStandardNames() {
        val keys = standardAudioConstraints().map { it.first }
        assertEquals(listOf("echoCancellation", "autoGainControl", "noiseSuppression"), keys)
        // Standard names, not the deprecated goog* prefix.
        assertTrue(keys.none { it.startsWith("goog") })
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun valuesAreAllTrue() {
        assertTrue(standardAudioConstraints().all { it.second == "true" })
    }

    @Test
    fun repeatedCallsAreStableAndFresh() {
        val first = standardAudioConstraints()
        repeat(200) {
            assertEquals(first, standardAudioConstraints())
        }
        assertFalse(first === standardAudioConstraints())
    }
}
