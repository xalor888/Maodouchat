package com.maodouchat.server.model

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ErrorResponseSerializationTest {

    @Test
    fun `message id round trips while legacy payload remains compatible`() {
        val encoded = Json.encodeToString(
            ErrorResponse(error = "send rejected", messageId = "m_failed")
        )

        assertTrue(encoded.contains("\"messageId\":\"m_failed\""))
        assertEquals("m_failed", Json.decodeFromString<ErrorResponse>(encoded).messageId)
        assertNull(Json.decodeFromString<ErrorResponse>("{\"error\":\"legacy\"}").messageId)
    }

    @Test
    fun `bound device id round trips without disturbing legacy payloads`() {
        val encoded = Json.encodeToString(
            ErrorResponse(
                error = "slot mismatch",
                code = "DEVICE_SESSION_SLOT_MISMATCH",
                boundDeviceId = 7,
            )
        )

        assertTrue(encoded.contains("\"boundDeviceId\":7"))
        assertEquals(7, Json.decodeFromString<ErrorResponse>(encoded).boundDeviceId)
        assertNull(Json.decodeFromString<ErrorResponse>("{\"error\":\"legacy\"}").boundDeviceId)
    }
}
