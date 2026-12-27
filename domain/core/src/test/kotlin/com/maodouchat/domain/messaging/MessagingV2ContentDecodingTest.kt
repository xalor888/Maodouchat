package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MessagingV2ContentDecodingTest {

    @Test
    fun decodesValidPayloadAndIgnoresUnknownFields() {
        val decoded = decodeMessagingV2ContentFailSafe(
            """{"version":2,"type":"TEXT","body":"hello","futureField":true,"nested":{"k":1}}""",
        )
        assertNotNull(decoded)
        assertEquals(2, decoded.version)
        assertEquals("TEXT", decoded.type)
        assertEquals("hello", decoded.body)
    }

    @Test
    fun failsClosedOnMalformedJsonMissingRequiredFieldOrWrongType() {
        assertNull(decodeMessagingV2ContentFailSafe("{broken"))
        assertNull(decodeMessagingV2ContentFailSafe("""{"body":"missing type"}"""))
        assertNull(decodeMessagingV2ContentFailSafe("""{"version":"not-an-int","type":"TEXT"}"""))
    }
}
