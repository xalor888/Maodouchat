package com.maodouchat.core.realtime

import com.maodouchat.core.network.SyncApi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEventModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `decodes server SyncPage JSON verbatim including nullable and unknown fields`() {
        val raw = """
            {
              "events": [
                {
                  "pts": 11,
                  "kind": "MESSAGE",
                  "conversationId": "dm_1",
                  "payloadRef": "msg_1",
                  "createdAt": 1700000000100,
                  "extraServerField": "ignored"
                },
                {
                  "pts": 12,
                  "kind": "PRESENCE",
                  "conversationId": null,
                  "payloadRef": null,
                  "createdAt": 1700000000200
                }
              ],
              "nextPts": 12,
              "hasMore": true,
              "serverNote": "ok"
            }
        """.trimIndent()

        val page = json.decodeFromString(SyncPage.serializer(), raw)

        assertEquals(2, page.events.size)
        assertEquals(
            SyncEvent(
                pts = 11L,
                kind = SyncEventKind.MESSAGE,
                conversationId = "dm_1",
                payloadRef = "msg_1",
                createdAt = 1700000000100L,
            ),
            page.events[0],
        )
        assertEquals(12L, page.events[1].pts)
        assertEquals(SyncEventKind.PRESENCE, page.events[1].kind)
        assertNull(page.events[1].conversationId)
        assertNull(page.events[1].payloadRef)
        assertEquals(1700000000200L, page.events[1].createdAt)
        assertEquals(12L, page.nextPts)
        assertTrue(page.hasMore)
    }

    @Test
    fun `encodes SyncAckRequest and decodes SyncAckResponse matching server schema`() {
        val encoded = json.encodeToString(SyncAckRequest.serializer(), SyncAckRequest(pts = 42L))
        assertEquals("""{"pts":42}""", encoded)

        val decoded = json.decodeFromString(SyncAckResponse.serializer(), """{"pts":42}""")
        assertEquals(SyncAckResponse(pts = 42L), decoded)
    }

    @Test
    fun `decodes event with omitted optional fields`() {
        val raw = """{"pts":5,"kind":"CONVERSATION","createdAt":999}"""
        val event = json.decodeFromString(SyncEvent.serializer(), raw)
        assertEquals(5L, event.pts)
        assertEquals(SyncEventKind.CONVERSATION, event.kind)
        assertNull(event.conversationId)
        assertNull(event.payloadRef)
        assertEquals(999L, event.createdAt)
    }

    @Test
    fun `SyncApi is an interface in core network`() {
        assertTrue(SyncApi::class.java.isInterface)
        assertFalse(SyncApi.DEFAULT_LIMIT <= 0)
        assertTrue(SyncApi.MAX_LIMIT >= SyncApi.DEFAULT_LIMIT)
    }
}
