package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DecryptedEnvelopeContentTest {

    private val dataPayload = """{"version":1,"type":"TEXT","body":"hello"}"""

    @Test
    fun `a matching data payload commits`() {
        assertEquals(
            MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            decryptedEnvelopeContent("DATA", dataPayload),
        )
    }

    @Test
    fun `a valid event payload commits under the event kind`() {
        val eventPayload = """{"version":1,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}"""
        val content = decryptedEnvelopeContent("EVENT", eventPayload)
        assertEquals("EVENT", content?.type)
        assertEquals("DELETE", content?.event?.action)
    }

    @Test
    fun `a kind disguised as a receipt does not commit a data payload`() {
        assertNull(decryptedEnvelopeContent("RECEIPT", dataPayload))
    }

    @Test
    fun `a play receipt payload commits under the receipt kind`() {
        val playPayload =
            """{"version":1,"type":"EVENT","event":{"action":"PLAY_RECEIPT","targetMessageId":"m1","status":"PLAYED"}}"""
        val content = decryptedEnvelopeContent("RECEIPT", playPayload)
        assertEquals("EVENT", content?.type)
        assertEquals("PLAY_RECEIPT", content?.event?.action)
        assertEquals("PLAYED", content?.event?.status)
    }

    @Test
    fun `delivery and read receipts still commit under the receipt kind`() {
        for (action in listOf("DELIVERY_RECEIPT", "READ_RECEIPT")) {
            val payload =
                """{"version":1,"type":"EVENT","event":{"action":"$action","targetMessageId":"m1"}}"""
            assertEquals(action, decryptedEnvelopeContent("RECEIPT", payload)?.event?.action)
        }
    }

    @Test
    fun `an unknown receipt action still does not commit`() {
        val unknownPayload =
            """{"version":1,"type":"EVENT","event":{"action":"FROBNICATE","targetMessageId":"m1"}}"""
        assertNull(decryptedEnvelopeContent("RECEIPT", unknownPayload))
    }

    @Test
    fun `undecodable plaintext does not commit`() {
        assertNull(decryptedEnvelopeContent("DATA", "not-json{{{"))
    }

    @Test
    fun `a data payload with an unknown field still commits`() {
        assertEquals(
            MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            decryptedEnvelopeContent(
                "DATA",
                """{"version":1,"type":"TEXT","body":"hello","futureField":123}""",
            ),
        )
    }

    @Test
    fun `an event payload with an unknown field still commits`() {
        val content = decryptedEnvelopeContent(
            "EVENT",
            """{"version":1,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1","futureActionField":1}}""",
        )
        assertEquals("DELETE", content?.event?.action)
    }

    @Test
    fun `a receipt payload with an unknown field still commits`() {
        val content = decryptedEnvelopeContent(
            "RECEIPT",
            """{"version":1,"type":"EVENT","event":{"action":"READ_RECEIPT","targetMessageId":"m1","futureReceiptField":1}}""",
        )
        assertEquals("READ_RECEIPT", content?.event?.action)
    }

    @Test
    fun `an unsupported data version degrades to readable content instead of being dropped`() {
        val decision = decideDecryptedEnvelopeContent(
            "DATA",
            """{"version":3,"type":"TEXT","body":"hello","futureField":123}""",
        )
        val degraded = assertIs<MessagingV2ContentDecision.Degrade>(decision)
        assertEquals("hello", degraded.content.body)
        assertEquals("unsupported_version:3", degraded.reason)
        assertNotNull(decryptedEnvelopeContent("DATA", """{"version":3,"type":"TEXT","body":"hello"}"""))
    }

    @Test
    fun `an unsupported data version without a body keeps an explicit placeholder`() {
        val content = decryptedEnvelopeContent("DATA", """{"version":3,"type":"TEXT"}""")
        assertEquals("[unsupported_version:3]", content?.body)
    }

    @Test
    fun `an unknown data type degrades to text instead of leaking an unknown wire type`() {
        val decision = decideDecryptedEnvelopeContent(
            "DATA",
            """{"version":1,"type":"FUTURE_CARD","body":"readable"}""",
        )
        val degraded = assertIs<MessagingV2ContentDecision.Degrade>(decision)
        assertEquals("TEXT", degraded.content.type)
        assertEquals("readable", degraded.content.body)
        assertEquals("unsupported_type:FUTURE_CARD", degraded.reason)
    }

    @Test
    fun `an unsupported event version is rejected with an explicit reason`() {
        val decision = decideDecryptedEnvelopeContent(
            "EVENT",
            """{"version":3,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}""",
        )
        assertEquals(
            MessagingV2ContentDecision.Reject("unsupported_version:3"),
            decision,
        )
        assertNull(decryptedEnvelopeContent("EVENT", """{"version":3,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}"""))
    }

    @Test
    fun `an unsupported receipt version is rejected with an explicit reason`() {
        val decision = decideDecryptedEnvelopeContent(
            "RECEIPT",
            """{"version":3,"type":"EVENT","event":{"action":"READ_RECEIPT","targetMessageId":"m1"}}""",
        )
        assertEquals(
            MessagingV2ContentDecision.Reject("unsupported_version:3"),
            decision,
        )
    }

    @Test
    fun `an unknown event action is rejected with an explicit reason`() {
        val decision = decideDecryptedEnvelopeContent(
            "EVENT",
            """{"version":1,"type":"EVENT","event":{"action":"FROBNICATE","targetMessageId":"m1"}}""",
        )
        assertEquals(
            MessagingV2ContentDecision.Reject("unsupported_event_action:FROBNICATE"),
            decision,
        )
    }

    @Test
    fun `an unknown event type is rejected with an explicit reason`() {
        val decision = decideDecryptedEnvelopeContent(
            "EVENT",
            """{"version":1,"type":"FUTURE_EVENT","event":{"action":"EDIT","targetMessageId":"m1"}}""",
        )
        assertEquals(
            MessagingV2ContentDecision.Reject("content_type_mismatch:EVENT:FUTURE_EVENT"),
            decision,
        )
    }

    @Test
    fun `an undecodable payload is rejected with an explicit reason`() {
        assertEquals(
            MessagingV2ContentDecision.Reject("undecodable_content"),
            decideDecryptedEnvelopeContent("DATA", "not-json{{{"),
        )
    }
}
