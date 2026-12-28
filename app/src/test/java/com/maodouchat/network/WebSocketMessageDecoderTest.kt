package com.maodouchat.network

import com.maodouchat.core.model.WebSocketErrorKind
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.core.model.WsMessage
import com.maodouchat.core.model.PinnedMessageDto
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.Test

class WebSocketMessageDecoderTest {

    @Test
    fun decodesMalformedEnvelopeAsEnvelopeParseError() {
        val result = assertIs<WebSocketDecodeResult.Error>(
            WebSocketMessageDecoder.decodeEnvelope("{broken-json"),
        )
        assertEquals(WebSocketErrorKind.ENVELOPE_PARSE, result.kind)
    }

    @Test
    fun ignoresUnknownMessageType() {
        assertNull(WebSocketMessageDecoder.decode(WsMessage("UNKNOWN_EVENT", "{}")))
    }

    @Test
    fun decodesInboxAvailableV2WithAndWithoutPts() {
        val withPts = assertIs<WebSocketDecodeResult.Event>(
            WebSocketMessageDecoder.decode(WsMessage("INBOX_AVAILABLE_V2", """{"pts":42}""")),
        )
        assertEquals(WebSocketEvent.InboxAvailableV2WithPts(42L), withPts.event)

        val fallback = assertIs<WebSocketDecodeResult.Event>(
            WebSocketMessageDecoder.decode(WsMessage("INBOX_AVAILABLE_V2", "{invalid")),
        )
        assertEquals(WebSocketEvent.InboxAvailableV2, fallback.event)
    }

    @Test
    fun decodesAdminBroadcastTypedFallbackAndError() {
        val typed = assertIs<WebSocketDecodeResult.Event>(
            WebSocketMessageDecoder.decode(
                WsMessage("ADMIN_BROADCAST", """{"title":"Notice","text":"Body","ts":123}"""),
            ),
        )
        assertEquals(WebSocketEvent.AdminBroadcast("Notice", "Body", 123L), typed.event)

        val fallback = assertIs<WebSocketDecodeResult.Event>(
            WebSocketMessageDecoder.decode(
                WsMessage("ADMIN_BROADCAST", """{"text":null,"ts":"456"}"""),
            ),
        )
        assertEquals(WebSocketEvent.AdminBroadcast("System", "", 456L), fallback.event)

        val error = assertIs<WebSocketDecodeResult.Error>(
            WebSocketMessageDecoder.decode(WsMessage("ADMIN_BROADCAST", "not-json")),
        )
        assertEquals(WebSocketErrorKind.MESSAGE_PARSE, error.kind)
    }

    @Test
    fun decodesSimpleSocialAndTopicEvents() {
        assertEquals(
            WebSocketEvent.PostDeleted("p1"),
            decodeEvent("POST_DELETED", """{"postId":"p1"}"""),
        )
        assertEquals(
            WebSocketEvent.PostCommentsChanged("p2"),
            decodeEvent("POST_COMMENTS_CHANGED", """{"postId":"p2"}"""),
        )
        assertEquals(
            WebSocketEvent.StoriesChanged("u1"),
            decodeEvent("STORIES_CHANGED", """{"authorId":"u1"}"""),
        )
        assertEquals(
            WebSocketEvent.ChatTopicsChanged("c1"),
            decodeEvent("CHAT_TOPICS_CHANGED", """{"chatId":"c1"}"""),
        )
        assertEquals(
            WebSocketEvent.ChatTopicReadChanged(
                chatId = "c1",
                topicId = "t1",
                lastReadMessageId = "m9",
                lastReadTimestampMs = 100L,
                markedUnread = true,
                unreadCount = 3,
                firstUnreadMessageId = "m7",
                updatedAtMs = 200L,
            ),
            decodeEvent(
                "CHAT_TOPIC_READ_CHANGED",
                """{"chatId":"c1","topicId":"t1","lastReadMessageId":"m9","lastReadTimestampMs":100,"markedUnread":true,"unreadCount":3,"firstUnreadMessageId":"m7","updatedAtMs":200}""",
            ),
        )
    }

    @Test
    fun decodesChatStatePresenceTypingAndGroupRevisionEvents() {
        assertEquals(
            WebSocketEvent.PinnedMessagesUpdated(
                chatId = "c1",
                actorId = "u1",
                pins = listOf(PinnedMessageDto("c1", "m1", "u1", 99L)),
            ),
            decodeEvent(
                "PINNED_MESSAGES_UPDATED",
                """{"chatId":"c1","actorId":"u1","pins":[{"chatId":"c1","messageId":"m1","pinnedBy":"u1","pinnedAt":99}]}""",
            ),
        )
        assertEquals(
            WebSocketEvent.DisappearingMessagesUpdated("c1", 60, 500L),
            decodeEvent("DISAPPEARING_MESSAGES_UPDATED", """{"chatId":"c1","seconds":60,"updatedAt":500}"""),
        )
        assertEquals(
            WebSocketEvent.UserOnline("u1", true, 1234L, onlineRevoked = false, statusRevoked = true),
            decodeEvent(
                "USER_STATUS",
                """{"userId":"u1","isOnline":true,"lastSeen":1234,"onlineRevoked":false,"statusRevoked":true}""",
            ),
        )
        assertEquals(
            WebSocketEvent.UserTyping("u1", "c1", true),
            decodeEvent("USER_TYPING", """{"userId":"u1","chatId":"c1","isTyping":true}"""),
        )
        assertEquals(
            WebSocketEvent.GroupRevisionChanged("g1", 7L, "ADD", "admin", "u2"),
            decodeEvent(
                "GROUP_REVISION_CHANGED",
                """{"chatId":"g1","memberRevision":7,"reason":"ADD","actorId":"admin","targetUserId":"u2"}""",
            ),
        )
    }

    @Test
    fun decodesFriendRequestGroupInviteGroupPlaySignalingAndServerError() {
        val friendPayload = """{"action":"CREATED","request":{"id":"fr1","fromUser":{"id":"u1","name":"A"},"toUser":{"id":"u2","name":"B"},"status":"PENDING"}}"""
        val friendEvent = assertIs<WebSocketEvent.FriendRequestUpdated>(decodeEvent("FRIEND_REQUEST", friendPayload))
        assertEquals("CREATED", friendEvent.action)
        assertEquals("fr1", friendEvent.request.id)

        val invitePayload = """{"action":"CREATED","invite":{"id":"inv1","chatId":"g1","userId":"u2"}}"""
        val inviteEvent = assertIs<WebSocketEvent.GroupInviteUpdated>(decodeEvent("GROUP_INVITE", invitePayload))
        assertEquals("CREATED", inviteEvent.action)
        assertEquals("inv1", inviteEvent.invite.id)

        val groupPlayPayload = """{"event":"checkin_updated","data":{"chatId":"g1"}}"""
        assertEquals(
            WebSocketEvent.GroupPlayUpdated("g1", "checkin_updated", groupPlayPayload),
            decodeEvent("GROUP_PLAY_UPDATE", groupPlayPayload),
        )

        assertEquals(
            WebSocketEvent.SignalingReceived(
                fromUserId = "u1",
                type = "offer",
                payload = "sdp",
                callId = "call1",
                groupId = "g1",
                groupMemberIds = listOf("u1", "u2"),
                groupInvite = true,
                epoch = 2L,
                sequence = 5L,
                idempotencyKey = "idem",
            ),
            decodeEvent(
                "SIGNALING",
                """{"fromUserId":"u1","type":"offer","payload":"sdp","callId":"call1","groupId":"g1","groupMemberIds":["u1","u2"],"groupInvite":true,"epoch":2,"sequence":5,"idempotencyKey":"idem"}""",
            ),
        )

        assertEquals(
            WebSocketEvent.ServerError(code = "RATE_LIMITED", retryAfterSeconds = 5L, message = "slow down"),
            decodeEvent("ERROR", """{"error":"slow down","code":"RATE_LIMITED","retryAfterSeconds":5}"""),
        )
    }

    @Test
    fun mapsMalformedPayloadsToExpectedErrorKinds() {
        val expectedErrors = listOf(
            "POST_DELETED" to WebSocketErrorKind.POST_DELETE_PARSE,
            "POST_COMMENTS_CHANGED" to WebSocketErrorKind.POST_COMMENTS_CHANGED_PARSE,
            "STORIES_CHANGED" to WebSocketErrorKind.STORIES_CHANGED_PARSE,
            "CHAT_TOPICS_CHANGED" to WebSocketErrorKind.CHAT_TOPICS_CHANGED_PARSE,
            "CHAT_TOPIC_READ_CHANGED" to WebSocketErrorKind.CHAT_TOPIC_READ_CHANGED_PARSE,
            "PINNED_MESSAGES_UPDATED" to WebSocketErrorKind.PIN_PARSE,
            "DISAPPEARING_MESSAGES_UPDATED" to WebSocketErrorKind.DISAPPEARING_PARSE,
            "USER_STATUS" to WebSocketErrorKind.USER_STATUS_PARSE,
            "USER_TYPING" to WebSocketErrorKind.TYPING_PARSE,
            "GROUP_REVISION_CHANGED" to WebSocketErrorKind.GROUP_REVISION_PARSE,
            "FRIEND_REQUEST" to WebSocketErrorKind.FRIEND_REQUEST_PARSE,
            "GROUP_INVITE" to WebSocketErrorKind.FRIEND_REQUEST_PARSE,
            "GROUP_PLAY_UPDATE" to WebSocketErrorKind.MESSAGE_PARSE,
            "SIGNALING" to WebSocketErrorKind.SIGNALING_PARSE,
            "ERROR" to WebSocketErrorKind.ENVELOPE_PARSE,
        )
        for ((type, expectedKind) in expectedErrors) {
            val error = assertIs<WebSocketDecodeResult.Error>(
                WebSocketMessageDecoder.decode(WsMessage(type, "{invalid")),
                "Expected error for type $type",
            )
            assertEquals(expectedKind, error.kind, "Unexpected error kind for $type")
        }
    }

    private fun decodeEvent(type: String, payload: String): WebSocketEvent {
        val decoded = assertIs<WebSocketDecodeResult.Event>(
            WebSocketMessageDecoder.decode(WsMessage(type, payload)),
        )
        return decoded.event
    }
}
