package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixTimelineUpdate
import com.maodouchat.feature.matrix.domain.applyTimelineUpdate
import com.maodouchat.feature.matrix.domain.applyTimelineUpdates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixTimelineReducerTest {

    @Test
    fun `encrypted room send and receive keeps both sides in plaintext`() {
        val local = message(
            id = "local-txn-1",
            body = "hello",
            own = true,
            state = MatrixMessage.SendState.SENDING,
        )
        var timeline = listOf<MatrixMessage>()
        timeline = timeline.applyTimelineUpdate(MatrixTimelineUpdate.PushBack(local))

        val echo = local.copy(
            eventId = "\$event-a",
            sendState = MatrixMessage.SendState.SENT,
        )
        timeline = timeline.applyTimelineUpdate(MatrixTimelineUpdate.Set(0, echo))

        val remote = message(
            id = "\$event-b",
            body = "hello",
            own = false,
            sender = "@e2e_bob:mdmatrix.local",
            name = "Bob",
        )
        timeline = timeline.applyTimelineUpdate(MatrixTimelineUpdate.PushBack(remote))

        assertEquals(listOf("\$event-a", "\$event-b"), timeline.map { it.eventId })
        assertEquals(listOf("hello", "hello"), timeline.map { it.body })
        assertTrue(timeline.all { it.isEncryptedRoom })
        assertTrue(timeline.none { it.decryptionFailed })
        assertEquals(MatrixMessageKind.TEXT, timeline.last().kind)
        assertEquals(MatrixMessage.SendState.SENT, timeline.first().sendState)
    }

    @Test
    fun `append set and remove follow sdk diff semantics`() {
        val a = message("\$a", "a")
        val b = message("\$b", "b")
        val c = message("\$c", "c")
        var timeline = listOf<MatrixMessage>()
        timeline = timeline.applyTimelineUpdates(
            listOf(
                MatrixTimelineUpdate.Reset(listOf(a, b)),
                MatrixTimelineUpdate.Insert(1, c),
                MatrixTimelineUpdate.Set(0, a.copy(body = "a2")),
                MatrixTimelineUpdate.Remove(2),
            ),
        )
        assertEquals(2, timeline.size)
        assertEquals("a2", timeline[0].body)
        assertEquals("\$c", timeline[1].eventId)
    }

    @Test
    fun `out of range updates do not crash the timeline`() {
        val timeline = listOf(message("\$a", "a"))
        assertEquals(timeline, timeline.applyTimelineUpdate(MatrixTimelineUpdate.Set(9, message("\$x", "x"))))
        assertEquals(timeline, timeline.applyTimelineUpdate(MatrixTimelineUpdate.Remove(-1)))
        assertEquals(emptyList<MatrixMessage>(), timeline.applyTimelineUpdate(MatrixTimelineUpdate.Clear))
        assertTrue(timeline.applyTimelineUpdate(MatrixTimelineUpdate.Truncate(0)).isEmpty())
        assertTrue(timeline.applyTimelineUpdate(MatrixTimelineUpdate.Truncate(5)).isNotEmpty())
    }

    @Test
    fun `decryption failure is surfaced instead of silently dropping`() {
        val encrypted = message(
            id = "\$enc",
            body = "无法解密的消息",
            kind = MatrixMessageKind.ENCRYPTED,
            decryptionFailed = true,
        )
        val timeline = listOf<MatrixMessage>().applyTimelineUpdate(MatrixTimelineUpdate.PushBack(encrypted))
        assertTrue(timeline.single().decryptionFailed)
        assertEquals(MatrixMessageKind.ENCRYPTED, timeline.single().kind)
    }

    @Test
    fun `remote echo removes the optimistic sending row`() {
        val local = message(
            id = "local-txn-2",
            body = "hello",
            own = true,
            state = MatrixMessage.SendState.SENDING,
        )
        val echo = message(
            id = "\$echo",
            body = "hello",
            own = true,
            state = MatrixMessage.SendState.SENT,
        )
        val timeline = listOf<MatrixMessage>()
            .applyTimelineUpdate(MatrixTimelineUpdate.PushBack(local))
            .applyTimelineUpdate(MatrixTimelineUpdate.PushBack(echo))
        assertEquals(1, timeline.size)
        assertEquals("\$echo", timeline.single().eventId)
    }

    private fun message(
        id: String,
        body: String,
        own: Boolean = false,
        sender: String = "@e2e_alice:mdmatrix.local",
        name: String? = "Alice",
        state: MatrixMessage.SendState = MatrixMessage.SendState.SENT,
        kind: MatrixMessageKind = MatrixMessageKind.TEXT,
        decryptionFailed: Boolean = false,
    ) = MatrixMessage(
        eventId = id,
        roomId = "!room:mdmatrix.local",
        senderId = sender,
        senderName = name,
        body = body,
        timestamp = 1_700_000_000_000,
        isOwn = own,
        sendState = state,
        kind = kind,
        isEncryptedRoom = true,
        decryptionFailed = decryptionFailed,
    )
}
