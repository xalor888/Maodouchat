package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DuplicateEnvelopeRecoveryTest {

    private val dataPayload = """{"version":1,"type":"TEXT","body":"hello"}"""

    @Test
    fun `no journal but a projected message is acknowledged`() = runTest {
        var checks = 0
        val recovery = decideDuplicateRecovery("DATA", null) { checks++; true }
        assertEquals(DuplicateEnvelopeRecovery.Acknowledge, recovery)
        assertEquals(1, checks, "没有 journal 时必须查一次投影")
    }

    @Test
    fun `no journal and no projection is uncommitted`() = runTest {
        assertEquals(
            DuplicateEnvelopeRecovery.Uncommitted,
            decideDuplicateRecovery("DATA", null) { false },
        )
    }

    @Test
    fun `a blank journal counts as no journal`() = runTest {
        var checks = 0
        val recovery = decideDuplicateRecovery("DATA", "   ") { checks++; false }
        assertEquals(DuplicateEnvelopeRecovery.Uncommitted, recovery)
        assertEquals(1, checks, "空白 journal 必须当成缺失，走投影查询")
    }

    @Test
    fun `a journaled data payload recovers without a projection check`() = runTest {
        var checks = 0
        val recovery = decideDuplicateRecovery("DATA", dataPayload) { checks++; true }
        assertEquals(
            DuplicateEnvelopeRecovery.Recover(
                MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            ),
            recovery,
        )
        assertEquals(0, checks, "journal 可用时不该再查投影")
    }

    @Test
    fun `an unparseable journal is discarded`() = runTest {
        assertEquals(
            DuplicateEnvelopeRecovery.DiscardJournal,
            decideDuplicateRecovery("DATA", "not-json{{{") { error("must not check the projection") },
        )
    }

    @Test
    fun `a journaled payload failing the content policy records the reason instead of dropping silently`() = runTest {
        var checks = 0
        val recovery = decideDuplicateRecovery("RECEIPT", dataPayload) { checks++; true }
        assertEquals(
            DuplicateEnvelopeRecovery.Unsupported("content_type_mismatch:RECEIPT:TEXT"),
            recovery,
        )
        assertEquals(0, checks, "journal 可用时不该再查投影")
    }

    @Test
    fun `a journaled event payload recovers`() = runTest {
        val eventPayload = """{"version":1,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}"""
        val recovery = decideDuplicateRecovery("EVENT", eventPayload) { false }
        assertTrue(recovery is DuplicateEnvelopeRecovery.Recover)
        assertEquals("EVENT", recovery.content.type)
        assertEquals("DELETE", recovery.content.event?.action)
    }

    @Test
    fun `a journaled play receipt recovers`() = runTest {
        val playPayload =
            """{"version":1,"type":"EVENT","event":{"action":"PLAY_RECEIPT","targetMessageId":"m1","status":"PLAYED"}}"""
        val recovery = decideDuplicateRecovery("RECEIPT", playPayload) {
            error("journal 可用时不该再查投影")
        }
        assertTrue(recovery is DuplicateEnvelopeRecovery.Recover)
        assertEquals("PLAY_RECEIPT", recovery.content.event?.action)
    }

    @Test
    fun `a journaled unknown receipt action is discarded`() = runTest {
        val unknownPayload =
            """{"version":1,"type":"EVENT","event":{"action":"FROBNICATE","targetMessageId":"m1"}}"""
        assertEquals(
            DuplicateEnvelopeRecovery.Unsupported("unsupported_event_action:FROBNICATE"),
            decideDuplicateRecovery("RECEIPT", unknownPayload) {
                error("journal 可用时不该再查投影")
            },
        )
    }

    @Test
    fun `a journaled payload with unknown fields recovers`() = runTest {
        val recovery = decideDuplicateRecovery(
            "DATA",
            """{"version":1,"type":"TEXT","body":"hello","futureField":123}""",
        ) { error("journal 可用时不该再查投影") }
        assertEquals(
            DuplicateEnvelopeRecovery.Recover(
                MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            ),
            recovery,
        )
    }

    @Test
    fun `a journaled newer data payload recovers degraded content`() = runTest {
        val recovery = decideDuplicateRecovery(
            "DATA",
            """{"version":3,"type":"TEXT","body":"hello"}""",
        ) { error("journal 可用时不该再查投影") }
        val recovered = assertTrue(recovery is DuplicateEnvelopeRecovery.Recover)
        assertEquals("hello", (recovery as DuplicateEnvelopeRecovery.Recover).content.body)
    }

    @Test
    fun `a journaled newer event payload records the unsupported version`() = runTest {
        val recovery = decideDuplicateRecovery(
            "EVENT",
            """{"version":3,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}""",
        ) { error("journal 可用时不该再查投影") }
        assertEquals(
            DuplicateEnvelopeRecovery.Unsupported("unsupported_version:3"),
            recovery,
        )
    }
}
