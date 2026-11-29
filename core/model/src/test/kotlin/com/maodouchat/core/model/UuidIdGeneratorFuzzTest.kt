// Fuzz / random-oracle tests for UuidIdGenerator (checklist line 931, 235th block).
// Test-only, zero production changes. The oracle is the format rule read from the
// production file: "<prefix>_" + the first 16 hex chars of a dash-stripped UUID.
package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val HEX235 = "0123456789abcdef"

private fun randomPrefix235(r: Random): String {
    val alphabet = "abcXYZ019_-.:/\\ \t@#%+="
    val len = r.nextInt(0, 13)
    return buildString {
        repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) }
    }
}

private fun formatOracle235(prefix: String, id: String): Boolean {
    if (!id.startsWith("${prefix}_")) return false
    val suffix = id.removePrefix("${prefix}_")
    return suffix.length == 16 && suffix.all { it in HEX235 }
}

class UuidIdGeneratorFuzzTest {

    @Test
    fun randomPrefixKeepsFormat() {
        val r = Random(235301)
        repeat(300) { iter ->
            val prefix = randomPrefix235(r)
            val id = UuidIdGenerator.nextId(prefix)
            assertTrue(formatOracle235(prefix, id), "prefix=$prefix id=$id iter=$iter")
        }
    }

    @Test
    fun randomUnicodePrefixKeepsFormat() {
        val r = Random(235302)
        val alphabet = "你好世界абвéüø_-"
        repeat(300) { iter ->
            val len = r.nextInt(0, 9)
            val prefix = buildString { repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) } }
            val id = UuidIdGenerator.nextId(prefix)
            assertTrue(formatOracle235(prefix, id), "prefix=$prefix id=$id iter=$iter")
        }
    }

    @Test
    fun samePrefixCallsAreAllDistinct() {
        val ids = (1..300).map { UuidIdGenerator.nextId("msg") }.toSet()
        assertEquals(300, ids.size)
        assertTrue(ids.all { formatOracle235("msg", it) })
    }

    @Test
    fun pinnedPrefixes() {
        assertTrue(formatOracle235("msg", UuidIdGenerator.nextId("msg")))
        assertTrue(formatOracle235("", UuidIdGenerator.nextId("")))
        assertTrue(formatOracle235("a_b-c", UuidIdGenerator.nextId("a_b-c")))
        assertTrue(formatOracle235("MiXeD123", UuidIdGenerator.nextId("MiXeD123")))
        // The interface exists so callers can inject determinism; the fake below is the
        // same shape production code injects in tests.
        val fake = IdGenerator { prefix -> "${prefix}_fixed" }
        assertEquals("m_fixed", fake.nextId("m"))
        assertEquals("m_fixed", fake.nextId("m"))
    }
}
