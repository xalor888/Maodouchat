package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ServiceEnvelopeContentTest {

    private val dataPayload = """{"version":1,"type":"TEXT","body":"hello"}"""

    @Test
    fun `a bot sender on device zero with service plaintext commits`() {
        assertEquals(
            MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            serviceEnvelopeContent(
                senderUserId = "bot_helper",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = dataPayload,
            ),
        )
    }

    @Test
    fun `the system sender is accepted the same way`() {
        assertEquals(
            MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            serviceEnvelopeContent(
                senderUserId = "system",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = dataPayload,
            ),
        )
    }

    @Test
    fun `a nonzero device is not a service sender`() {
        assertNull(
            serviceEnvelopeContent(
                senderUserId = "bot_helper",
                senderDeviceId = 1,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = dataPayload,
            ),
        )
    }

    @Test
    fun `an ordinary user is not a service sender`() {
        assertNull(
            serviceEnvelopeContent(
                senderUserId = "u2",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = dataPayload,
            ),
        )
    }

    @Test
    fun `undecodable ciphertext is dropped`() {
        assertNull(
            serviceEnvelopeContent(
                senderUserId = "bot_helper",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = "not-json{{{",
            ),
        )
    }

    @Test
    fun `a service payload with an unknown field still commits`() {
        assertEquals(
            MessagingV2Content(version = 1, type = "TEXT", body = "hello"),
            serviceEnvelopeContent(
                senderUserId = "bot_helper",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = """{"version":1,"type":"TEXT","body":"hello","futureField":123}""",
            ),
        )
    }

    @Test
    fun `a newer service payload degrades to readable content instead of being dropped`() {
        val decision = decideServiceEnvelopeContent(
            senderUserId = "bot_helper",
            senderDeviceId = 0,
            ciphertextType = "SERVICE_PLAINTEXT",
            kind = "SERVICE",
            ciphertext = """{"version":2,"type":"TEXT","body":"hello","futureField":123}""",
        )
        val degraded = assertIs<MessagingV2ContentDecision.Degrade>(decision)
        assertEquals("hello", degraded.content.body)
        assertEquals("unsupported_version:2", degraded.reason)
    }

    @Test
    fun `a newer service event is rejected with an explicit reason`() {
        val decision = decideServiceEnvelopeContent(
            senderUserId = "bot_helper",
            senderDeviceId = 0,
            ciphertextType = "SERVICE_PLAINTEXT",
            kind = "SERVICE",
            ciphertext = """{"version":2,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}""",
        )
        assertEquals(
            MessagingV2ContentDecision.Reject("unsupported_version:2"),
            decision,
        )
        assertNull(
            serviceEnvelopeContent(
                senderUserId = "bot_helper",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = """{"version":2,"type":"EVENT","event":{"action":"DELETE","targetMessageId":"m1"}}""",
            ),
        )
    }

    @Test
    fun `a much newer service data message degrades with the exact version reason`() {
        val decision = decideServiceEnvelopeContent(
            senderUserId = "system",
            senderDeviceId = 0,
            ciphertextType = "SERVICE_PLAINTEXT",
            kind = "SERVICE",
            ciphertext = """{"version":3,"type":"TEXT","body":"hello"}""",
        )
        val degraded = assertIs<MessagingV2ContentDecision.Degrade>(decision)
        assertEquals("unsupported_version:3", degraded.reason)
        assertEquals("hello", degraded.content.body)
    }

    @Test
    fun `an unknown service type degrades to text`() {
        val decision = decideServiceEnvelopeContent(
            senderUserId = "bot_helper",
            senderDeviceId = 0,
            ciphertextType = "SERVICE_PLAINTEXT",
            kind = "SERVICE",
            ciphertext = """{"version":1,"type":"FUTURE_CARD","body":"readable"}""",
        )
        val degraded = assertIs<MessagingV2ContentDecision.Degrade>(decision)
        assertEquals("TEXT", degraded.content.type)
        assertEquals("readable", degraded.content.body)
    }

    @Test
    fun `a service sender rejected before decoding records that reason`() {
        assertEquals(
            MessagingV2ContentDecision.Reject("service_sender_rejected"),
            decideServiceEnvelopeContent(
                senderUserId = "u2",
                senderDeviceId = 0,
                ciphertextType = "SERVICE_PLAINTEXT",
                kind = "SERVICE",
                ciphertext = dataPayload,
            ),
        )
    }
}
