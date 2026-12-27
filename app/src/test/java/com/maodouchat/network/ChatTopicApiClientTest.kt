package com.maodouchat.network

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.HttpChatTopicApiClient
import com.maodouchat.network.api.mapChatTopicError
import com.maodouchat.network.api.mapChatTopicErrorCode
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTopicApiClientTest {

    @Test
    fun `lists creates updates assigns and deletes topics with encoded path segments`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val client = HttpChatTopicApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "GET" && req.url.encodedPath == "/api/chats/grp%201/topics" -> Result.success(
                        """
                        {
                          "chatId": "grp 1",
                          "topics": [
                            {
                              "id": "t1",
                              "chatId": "grp 1",
                              "title": "Release",
                              "iconEmoji": "📢",
                              "isPinned": true,
                              "isClosed": false,
                              "createdBy": "u1",
                              "createdAtMs": 100,
                              "updatedAtMs": 200
                            }
                          ],
                          "assignments": [
                            {
                              "messageId": "m1",
                              "topicId": "t1",
                              "assignedBy": "u1",
                              "assignedAtMs": 150,
                              "senderUserId": "u2",
                              "serverTimestampMs": 140
                            }
                          ],
                          "readStates": [
                            {
                              "topicId": "t1",
                              "lastReadMessageId": "m0",
                              "lastReadTimestampMs": 120,
                              "markedUnread": true,
                              "unreadCount": 2,
                              "firstUnreadMessageId": "m1",
                              "updatedAtMs": 250
                            }
                          ],
                          "canManageTopics": true,
                          "canAssignOwnMessages": true,
                          "serverTimeMs": 300
                        }
                        """.trimIndent(),
                    )
                    req.method == "POST" && req.url.encodedPath == "/api/chats/grp%201/topics" -> Result.success(
                        """{"id":"t2","chatId":"grp 1","title":"QA","iconEmoji":"❓","isPinned":false,"isClosed":false,"createdBy":"u1","createdAtMs":300,"updatedAtMs":300}""",
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/chats/grp%201/topics/t2" -> Result.success(
                        """{"id":"t2","chatId":"grp 1","title":"QA","iconEmoji":"❓","isPinned":true,"isClosed":true,"createdBy":"u1","createdAtMs":300,"updatedAtMs":400}""",
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/chats/grp%201/messages/m%201/topic" -> Result.success(
                        """{"ok":true,"chatId":"grp 1","messageId":"m 1","topicId":"t2","updatedAtMs":450}""",
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/chats/grp%201/topics/t2" -> Result.success(
                        """{"ok":true,"chatId":"grp 1","topicId":"t2","deleted":true}""",
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/chats/grp%201/topics/t1/read" -> Result.success(
                        """{"ok":true,"chatId":"grp 1","changed":true,"readState":{"topicId":"t1","lastReadMessageId":"m1","lastReadTimestampMs":140,"markedUnread":false,"unreadCount":0,"firstUnreadMessageId":null,"updatedAtMs":500}}""",
                    )
                    req.method == "POST" && req.url.encodedPath == "/api/chats/grp%201/topics/read" -> Result.success(
                        """{"ok":true,"chatId":"grp 1","changedCount":1,"readStates":[{"topicId":"t1","lastReadMessageId":"m1","lastReadTimestampMs":140,"markedUnread":false,"unreadCount":0,"firstUnreadMessageId":null,"updatedAtMs":550}]}""",
                    )
                    else -> Result.failure(AssertionError("unexpected request: ${req.method} ${req.url}"))
                }
            },
        )

        val snapshot = client.getTopics("tok", "grp 1").getOrThrow()
        assertEquals(listOf("t1"), snapshot.data.topics.map { it.id })
        assertEquals(mapOf("m1" to "t1"), snapshot.data.messageTopicIds)
        assertEquals("u2", snapshot.data.messageMetaById["m1"]?.senderUserId)
        assertEquals(140L, snapshot.data.messageMetaById["m1"]?.serverTimestampMs)
        assertEquals(2, snapshot.data.readStates["t1"]?.unreadCount)
        assertTrue(snapshot.data.readStates["t1"]?.markedUnread == true)
        assertEquals("m1", snapshot.data.readStates["t1"]?.firstUnreadMessageId)
        assertTrue(snapshot.canManageTopics)
        assertTrue(snapshot.canAssignOwnMessages)
        assertEquals(300L, snapshot.serverTimeMs)

        val created = client.createTopic("tok", "grp 1", "QA", "❓").getOrThrow()
        assertEquals("t2", created.id)

        val updated = client.updateTopic("tok", "grp 1", "t2", isPinned = true, isClosed = true).getOrThrow()
        assertTrue(updated.isPinned)
        assertTrue(updated.isClosed)

        val updatedAtMs = client.assignMessage("tok", "grp 1", "m 1", "t2").getOrThrow()
        assertEquals(450L, updatedAtMs)

        val readState = client.updateTopicReadState("tok", "grp 1", "t1", lastReadMessageId = "m1").getOrThrow()
        assertEquals("m1", readState.lastReadMessageId)
        assertEquals(0, readState.unreadCount)
        assertEquals(500L, readState.updatedAtMs)

        val allReadStates = client.markAllTopicsRead("tok", "grp 1").getOrThrow()
        assertEquals(1, allReadStates.size)
        assertEquals(550L, allReadStates.single().updatedAtMs)

        assertTrue(client.deleteTopic("tok", "grp 1", "t2").getOrThrow())
        assertTrue(seenRequests.all { it.header("Authorization") == "Bearer tok" })
    }

    @Test
    fun `maps server codes and http statuses to domain errors`() {
        fun apiErr(status: Int, code: String? = null) = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = status,
            serverCode = code,
        )
        assertEquals(ChatTopicValidationError.BLANK_TITLE, mapChatTopicError(apiErr(400, "TOPIC_BLANK_TITLE")))
        assertEquals(ChatTopicValidationError.TITLE_TOO_LONG, mapChatTopicError(apiErr(400, "TOPIC_TITLE_TOO_LONG")))
        assertEquals(ChatTopicValidationError.DUPLICATE_TITLE, mapChatTopicError(apiErr(409, "TOPIC_DUPLICATE_TITLE")))
        assertEquals(ChatTopicValidationError.LIMIT_REACHED, mapChatTopicError(apiErr(409, "TOPIC_LIMIT_REACHED")))
        assertEquals(ChatTopicValidationError.ASSIGNMENT_LIMIT_REACHED, mapChatTopicError(apiErr(409, "TOPIC_ASSIGNMENT_LIMIT_REACHED")))
        assertEquals(ChatTopicValidationError.MUTED, mapChatTopicError(apiErr(403, "TOPIC_MUTED")))
        assertEquals(ChatTopicValidationError.MUTED, mapChatTopicErrorCode(403, "SENDER_MUTED"))
        assertEquals(ChatTopicValidationError.TOPIC_CLOSED, mapChatTopicError(apiErr(403, "TOPIC_CLOSED")))
        assertEquals(ChatTopicValidationError.FORBIDDEN, mapChatTopicError(apiErr(403, "TOPIC_FORBIDDEN")))
        assertEquals(ChatTopicValidationError.FORBIDDEN, mapChatTopicErrorCode(403, "SENDER_RESTRICTED"))
        assertEquals(ChatTopicValidationError.FORBIDDEN, mapChatTopicErrorCode(403, "NOT_PARTICIPANT"))
        assertEquals(ChatTopicValidationError.FORBIDDEN, mapChatTopicErrorCode(403, "CONVERSATION_BLOCKED"))
        assertEquals(ChatTopicValidationError.FORBIDDEN, mapChatTopicErrorCode(403, "CHANNEL_READ_ONLY"))
        assertEquals(ChatTopicValidationError.NOT_FOUND, mapChatTopicError(apiErr(404, "MESSAGE_NOT_FOUND")))
        assertEquals(ChatTopicValidationError.RATE_LIMITED, mapChatTopicError(apiErr(429)))
        assertEquals(ChatTopicValidationError.MAINTENANCE, mapChatTopicError(apiErr(503)))
        assertEquals(ChatTopicValidationError.NETWORK_ERROR, mapChatTopicError(IllegalStateException("offline")))
    }
}
