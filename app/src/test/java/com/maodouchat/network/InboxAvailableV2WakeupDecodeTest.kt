package com.maodouchat.network

import com.maodouchat.core.model.WebSocketEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class InboxAvailableV2WakeupDecodeTest {

    @Test
    fun `decodes wakeup payload with pts into InboxAvailableV2WithPts`() {
        assertEquals(
            WebSocketEvent.InboxAvailableV2WithPts(12345L),
            decodeInboxAvailableV2Event("""{"pts":12345}"""),
        )
        assertEquals(
            WebSocketEvent.InboxAvailableV2WithPts(0L),
            decodeInboxAvailableV2Event("""{"pts":0}"""),
        )
        assertEquals(
            WebSocketEvent.InboxAvailableV2WithPts(77L),
            decodeInboxAvailableV2Event("""{"pts":77,"extra":true}"""),
        )
    }

    @Test
    fun `falls back to legacy InboxAvailableV2 when pts missing or invalid`() {
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event("{}"))
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event(""))
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event("""{"pts":null}"""))
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event("""{"pts":-5}"""))
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event("""{"pts":"abc"}"""))
        assertEquals(WebSocketEvent.InboxAvailableV2, decodeInboxAvailableV2Event("{not-json"))
    }
}
