package com.maodouchat.server.plugins

import com.maodouchat.server.model.WsMessage
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class InboxAvailableV2WakeupTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `encodeInboxAvailableV2Wakeup embeds pts field when present`() {
        val raw = encodeInboxAvailableV2Wakeup(json, 12345L)
        val envelope = json.decodeFromString<WsMessage>(raw)
        assertEquals("INBOX_AVAILABLE_V2", envelope.type)

        val payload = json.parseToJsonElement(envelope.payload) as JsonObject
        assertEquals(setOf(INBOX_AVAILABLE_V2_PTS_FIELD), payload.keys)
        assertEquals(12345L, payload[INBOX_AVAILABLE_V2_PTS_FIELD]!!.jsonPrimitive.long)
    }

    @Test
    fun `encodeInboxAvailableV2Wakeup encodes zero pts explicitly`() {
        val raw = encodeInboxAvailableV2Wakeup(json, 0L)
        val envelope = json.decodeFromString<WsMessage>(raw)
        assertEquals("INBOX_AVAILABLE_V2", envelope.type)
        assertEquals("""{"pts":0}""", envelope.payload)
    }

    @Test
    fun `encodeInboxAvailableV2Wakeup falls back to empty object for null or negative pts`() {
        listOf(null, -1L, -99L).forEach { pts ->
            val raw = encodeInboxAvailableV2Wakeup(json, pts)
            val envelope = json.decodeFromString<WsMessage>(raw)
            assertEquals("INBOX_AVAILABLE_V2", envelope.type)
            assertEquals("{}", envelope.payload)
        }
    }

    @Test
    fun `publishInboxAvailableV2Wakeups resolves pts per recipient and isolates failures`() = runBlocking {
        val delivered = mutableListOf<Pair<String, WsMessage>>()
        val ptsByUser = mapOf(
            "u1" to 101L,
            "u3" to 303L,
        )

        publishInboxAvailableV2Wakeups(
            recipientUserIds = listOf("u1", "u2", "u3"),
            json = json,
            publish = { userId, message ->
                delivered += userId to json.decodeFromString<WsMessage>(message)
            },
            currentPtsProvider = { userId ->
                if (userId == "u2") throw IllegalStateException("db timeout")
                ptsByUser.getValue(userId)
            },
        )

        assertEquals(
            listOf(
                "u1" to WsMessage("INBOX_AVAILABLE_V2", """{"pts":101}"""),
                "u2" to WsMessage("INBOX_AVAILABLE_V2", "{}"),
                "u3" to WsMessage("INBOX_AVAILABLE_V2", """{"pts":303}"""),
            ),
            delivered,
        )
    }

    @Test
    fun `publishInboxAvailableV2Wakeups rethrows CancellationException`() {
        runBlocking {
            assertFailsWith<CancellationException> {
                publishInboxAvailableV2Wakeups(
                    recipientUserIds = listOf("u1"),
                    json = json,
                    publish = { _, _ -> },
                    currentPtsProvider = { throw CancellationException("cancelled") },
                )
            }
        }
    }
}
