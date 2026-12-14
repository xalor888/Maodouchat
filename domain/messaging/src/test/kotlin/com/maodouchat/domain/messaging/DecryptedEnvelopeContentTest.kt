package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun `an unsupported content version does not commit`() {
        assertNull(
            decryptedEnvelopeContent(
                "DATA",
                """{"version":3,"type":"TEXT","body":"hello"}""",
            ),
        )
    }
}
