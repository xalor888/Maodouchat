package com.maodouchat.call

import com.maodouchat.domain.calls.CallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRatingPolicyTest {

    @Test
    fun `parseDurationSeconds handles mmss hhmmss and rejects invalid values`() {
        assertEquals(0, CallRatingPolicy.parseDurationSeconds(""))
        assertEquals(0, CallRatingPolicy.parseDurationSeconds("00:00"))
        assertEquals(42, CallRatingPolicy.parseDurationSeconds("00:42"))
        assertEquals(125, CallRatingPolicy.parseDurationSeconds("02:05"))
        assertEquals(3_661, CallRatingPolicy.parseDurationSeconds("01:01:01"))
        assertEquals(0, CallRatingPolicy.parseDurationSeconds("12"))
        assertEquals(0, CallRatingPolicy.parseDurationSeconds("01:02:03:04"))
        assertEquals(0, CallRatingPolicy.parseDurationSeconds("-01:00"))
        assertEquals(0, CallRatingPolicy.parseDurationSeconds("ab:cd"))
    }

    @Test
    fun `prompt and hangUp stay rules only fire for connected error-free calls`() {
        assertTrue(CallRatingPolicy.shouldPrompt(CallState.DISCONNECTED, "00:12", null))
        assertFalse(CallRatingPolicy.shouldPrompt(CallState.DISCONNECTED, "00:00", null))
        assertFalse(CallRatingPolicy.shouldPrompt(CallState.DISCONNECTED, "00:12", "Network error"))
        assertFalse(CallRatingPolicy.shouldPrompt(CallState.CONNECTED, "00:12", null))
        assertFalse(CallRatingPolicy.shouldPrompt(CallState.RINGING, "00:12", null))

        assertTrue(CallRatingPolicy.shouldStayForRatingOnHangUp(CallState.CONNECTED, "00:05", null))
        assertFalse(CallRatingPolicy.shouldStayForRatingOnHangUp(CallState.CONNECTED, "00:00", null))
        assertFalse(CallRatingPolicy.shouldStayForRatingOnHangUp(CallState.CONNECTED, "00:05", "timeout"))
        assertFalse(CallRatingPolicy.shouldStayForRatingOnHangUp(CallState.CALLING, "00:05", null))
    }

    @Test
    fun `availableIssues and sanitizeIssues filter video, unknown keys, and 5-star ratings`() {
        assertEquals(
            listOf(CallRatingIssue.AUDIO, CallRatingIssue.ECHO, CallRatingIssue.NETWORK),
            CallRatingPolicy.availableIssues(isVideo = false),
        )
        assertEquals(
            CallRatingIssue.entries,
            CallRatingPolicy.availableIssues(isVideo = true),
        )

        assertEquals(
            listOf("audio", "network"),
            CallRatingPolicy.sanitizeIssues(listOf("network", "video", "unknown", "audio", "audio"), stars = 3, isVideo = false),
        )
        assertEquals(
            listOf("video", "network"),
            CallRatingPolicy.sanitizeIssues(listOf("network", "video"), stars = 2, isVideo = true),
        )
        assertEquals(
            emptyList<String>(),
            CallRatingPolicy.sanitizeIssues(listOf("audio", "video"), stars = 5, isVideo = true),
        )
        assertEquals(
            emptyList<String>(),
            CallRatingPolicy.sanitizeIssues(listOf("audio"), stars = 0, isVideo = true),
        )
    }

    @Test
    fun `autoDismissDelayMs pauses after interaction and speeds up after submit`() {
        assertEquals(800L, CallRatingPolicy.autoDismissDelayMs(showRating = false, interacted = false, submitted = false))
        assertEquals(8_000L, CallRatingPolicy.autoDismissDelayMs(showRating = true, interacted = false, submitted = false))
        assertNull(CallRatingPolicy.autoDismissDelayMs(showRating = true, interacted = true, submitted = false))
        assertEquals(1_200L, CallRatingPolicy.autoDismissDelayMs(showRating = true, interacted = true, submitted = true))
    }

    @Test
    fun `resolveKey prefers callId and falls back cleanly`() {
        assertEquals("call-42", CallRatingPolicy.resolveKey(" call-42 ", "peer-1", 999L))
        assertEquals("peer-1:999", CallRatingPolicy.resolveKey("  ", "peer-1", 999L))
        assertEquals("call:999", CallRatingPolicy.resolveKey("", "", 999L))
    }

    @Test
    fun `upsertRecord deduplicates sorts newest first and enforces cap`() {
        val older = CallRatingRecord("c1", "p1", "Alice", false, 3, listOf("echo"), 30, 100L)
        val updated = CallRatingRecord("c1", "p1", "Alice", false, 5, listOf("audio"), 30, 200L)
        val second = CallRatingRecord("c2", "p2", "Bob", true, 4, listOf("video"), 60, 150L)

        val merged = CallRatingPolicy.upsertRecord(listOf(older, second), updated)
        assertEquals(listOf("c1", "c2"), merged.map { it.key })
        assertEquals(5, merged.first().stars)
        assertEquals(emptyList<String>(), merged.first().issues)

        val capped = (1..5).fold(emptyList<CallRatingRecord>()) { acc, index ->
            CallRatingPolicy.upsertRecord(
                existing = acc,
                record = CallRatingRecord("k$index", "p$index", "User $index", false, 4, emptyList(), 10, index.toLong()),
                maxEntries = 3,
            )
        }
        assertEquals(listOf("k5", "k4", "k3"), capped.map { it.key })
    }

    @Test
    fun `encode and decode round-trip and skip malformed entries`() {
        val records = listOf(
            CallRatingRecord("c1", "p1", "Alice", true, 2, listOf("video", "echo", "bogus"), 95, 200L),
            CallRatingRecord("c2", "p2", "Bob", false, 5, listOf("audio"), 45, 300L),
        )
        val encoded = CallRatingPolicy.encodeRecords(records)
        val decoded = CallRatingPolicy.decodeRecords(encoded)
        assertEquals(listOf("c2", "c1"), decoded.map { it.key })
        assertEquals(emptyList<String>(), decoded[0].issues)
        assertEquals(listOf("echo", "video"), decoded[1].issues)

        assertEquals(emptyList<CallRatingRecord>(), CallRatingPolicy.decodeRecords("not-json"))
        val mixed = """[{"key":"null","stars":4},{"key":"ok","stars":3,"isVideo":false,"issues":["video","audio"],"ratedAt":10},{"key":"bad-stars","stars":9}]"""
        val sanitized = CallRatingPolicy.decodeRecords(mixed)
        assertEquals(1, sanitized.size)
        assertEquals("ok", sanitized[0].key)
        assertEquals(listOf("audio"), sanitized[0].issues)
    }
}
