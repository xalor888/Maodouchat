package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Message.withEncodedMeta / parsedLocation 随成员函数迁入 messaging 的测试；
// parsedContent / parsedMeta 的测试留守 core 的 MessageContentTest。
class MessageDerivedContentTest {

    private fun text(content: String) = Message(
        id = "m1", chatId = "c1", senderId = "u1",
        content = content, type = MessageType.TEXT,
    )

    @Test
    fun `withEncodedMeta round trips through parsedMeta`() {
        val msg = text("hello").withEncodedMeta(MessageMeta(forwardedFrom = "Alice"))
        assertEquals("hello", msg.parsedContent())
        assertEquals("Alice", msg.parsedMeta().forwardedFrom)
    }

    @Test
    fun `parsedLocation accepts valid payload and rejects bad latitude`() {
        val payload = LocationPayload(latitude = 31.2, longitude = 121.5, label = "外滩")
        val body = Json.encodeToString(payload)
        val loc = Message(
            id = "m2", chatId = "c1", senderId = "u1",
            content = body, type = MessageType.LOCATION,
        )
        assertEquals("外滩", loc.parsedLocation()?.label)
        val bad = Message(
            id = "m3", chatId = "c1", senderId = "u1",
            content = "{\"latitude\": 91.0, \"longitude\": 0.0}",
            type = MessageType.LOCATION,
        )
        assertNull(bad.parsedLocation())
        assertNull(text(body).parsedLocation())
    }

    @Test
    fun `parsedLocation accepts bot text marker with title and coordinates`() {
        val loc = Message(
            id = "m4", chatId = "c1", senderId = "bot_1",
            content = "\uD83D\uDCCD 外滩 31.230400,121.473700\n[location:31.2304,121.4737]",
            type = MessageType.LOCATION,
        )
        val payload = loc.parsedLocation()
        assertEquals(31.2304, payload?.latitude)
        assertEquals(121.4737, payload?.longitude)
        assertEquals("外滩", payload?.label)
    }

    @Test
    fun `parsedLocation rejects malformed or out of range bot text marker`() {
        val noMarker = Message(
            id = "m5", chatId = "c1", senderId = "bot_1",
            content = "\uD83D\uDCCD 外滩 31.230400,121.473700",
            type = MessageType.LOCATION,
        )
        assertNull(noMarker.parsedLocation())
        val outOfRange = Message(
            id = "m6", chatId = "c1", senderId = "bot_1",
            content = "\uD83D\uDCCD Bad 91.0,121.0\n[location:91.0,121.0]",
            type = MessageType.LOCATION,
        )
        assertNull(outOfRange.parsedLocation())
        val notCoordinates = Message(
            id = "m7", chatId = "c1", senderId = "bot_1",
            content = "\uD83D\uDCCD Bad\n[location:abc,def]",
            type = MessageType.LOCATION,
        )
        assertNull(notCoordinates.parsedLocation())
    }
}
