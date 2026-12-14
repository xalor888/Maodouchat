package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixIncomingMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixNotificationLabels
import com.maodouchat.feature.matrix.domain.MatrixNotificationPolicy
import com.maodouchat.feature.matrix.domain.MatrixNotificationRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixNotificationPolicyTest {

    @Test
    fun `background message produces a room notification`() {
        val content = MatrixNotificationPolicy.content(
            event = event(),
            appForeground = false,
            openRoomId = null,
            seenEventIds = emptySet(),
        )
        assertNotNull(content)
        assertEquals("加密测试房", content!!.title)
        assertEquals("Alice: hello", content.body)
        assertEquals("!room:mdmatrix.local", content.roomId)
        assertEquals(false, content.muted)
    }

    @Test
    fun `muted room only says xin xiao xi`() {
        val content = MatrixNotificationPolicy.content(
            event = event(muted = true, body = "secret body"),
            appForeground = false,
            openRoomId = null,
            seenEventIds = emptySet(),
        )
        assertEquals(MatrixNotificationPolicy.MUTED_BODY, content?.body)
        assertEquals("新消息", content?.body)
        assertEquals(true, content?.muted)
    }

    @Test
    fun `foreground in the same room suppresses the notification`() {
        assertNull(
            MatrixNotificationPolicy.content(
                event = event(),
                appForeground = true,
                openRoomId = "!room:mdmatrix.local",
                seenEventIds = emptySet(),
            ),
        )
        assertNotNull(
            MatrixNotificationPolicy.content(
                event = event(),
                appForeground = true,
                openRoomId = "!other:mdmatrix.local",
                seenEventIds = emptySet(),
            ),
        )
    }

    @Test
    fun `own messages and duplicates are ignored`() {
        assertNull(
            MatrixNotificationPolicy.content(
                event = event(own = true),
                appForeground = false,
                openRoomId = null,
                seenEventIds = emptySet(),
            ),
        )
        assertNull(
            MatrixNotificationPolicy.content(
                event = event(),
                appForeground = false,
                openRoomId = null,
                seenEventIds = setOf("\$event"),
            ),
        )
    }

    @Test
    fun `media previews are stable`() {
        assertEquals("[图片]", MatrixNotificationPolicy.previewFor(event(kind = MatrixMessageKind.IMAGE)))
        assertEquals("[文件]", MatrixNotificationPolicy.previewFor(event(kind = MatrixMessageKind.FILE)))
        assertEquals("[加密消息]", MatrixNotificationPolicy.previewFor(event(kind = MatrixMessageKind.ENCRYPTED)))
    }

    @Test
    fun `global notification off and dnd block matrix delivery`() {
        assertTrue(
            !MatrixNotificationPolicy.shouldDeliver(
                event = event(),
                appForeground = false,
                openRoomId = null,
                notificationsEnabled = false,
                inDnd = false,
            ),
        )
        assertTrue(
            !MatrixNotificationPolicy.shouldDeliver(
                event = event(),
                appForeground = false,
                openRoomId = null,
                notificationsEnabled = true,
                inDnd = true,
            ),
        )
        assertTrue(
            MatrixNotificationPolicy.shouldDeliver(
                event = event(),
                appForeground = false,
                openRoomId = null,
                notificationsEnabled = true,
                inDnd = false,
            ),
        )
    }

    @Test
    fun `preview disabled and localized labels are applied`() {
        val hidden = MatrixNotificationPolicy.content(
            event = event(),
            appForeground = false,
            openRoomId = null,
            seenEventIds = emptySet(),
            previewEnabled = false,
        )
        assertEquals("新消息", hidden?.body)

        val english = MatrixNotificationPolicy.content(
            event = event(kind = MatrixMessageKind.IMAGE),
            appForeground = false,
            openRoomId = null,
            seenEventIds = emptySet(),
            labels = MatrixNotificationLabels(image = "[Image]", mutedBody = "New message"),
        )
        assertEquals("Alice: [Image]", english?.body)
    }

    @Test
    fun `notification deep link round trips the room id`() {
        val roomId = "!abc:mdmatrix.local"
        val link = MatrixNotificationRoute.deepLink(roomId)
        assertTrue(link.startsWith("maodouchat://matrix/room?roomId="))
        assertEquals(roomId, MatrixNotificationRoute.roomIdFromDeepLink(link))
        assertNull(MatrixNotificationRoute.roomIdFromDeepLink("https://example.org"))
    }

    private fun event(
        muted: Boolean = false,
        own: Boolean = false,
        body: String = "hello",
        kind: MatrixMessageKind = MatrixMessageKind.TEXT,
    ) = MatrixIncomingMessage(
        eventId = "\$event",
        roomId = "!room:mdmatrix.local",
        roomName = "加密测试房",
        senderId = "@e2e_alice:mdmatrix.local",
        senderName = "Alice",
        body = body,
        kind = kind,
        timestamp = 1_700_000_000_000,
        isOwn = own,
        isMuted = muted,
        isEncryptedRoom = true,
    )
}
