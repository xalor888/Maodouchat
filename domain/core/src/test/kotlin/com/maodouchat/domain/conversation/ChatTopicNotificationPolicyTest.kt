package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatTopicNotificationPolicyTest {

    private val data = ChatTopicStoreData(
        topics = listOf(
            ChatTopic(id = "t1", title = "Design"),
            ChatTopic(id = "t2", title = "   "),
        ),
        messageTopicIds = mapOf("m2" to "t1", "m3" to "t2"),
    )

    @Test
    fun `message meta topic id resolves the topic title`() {
        val message = Message(
            id = "m1",
            chatId = "g1",
            senderId = "u1",
            content = "hello",
            meta = MessageMeta(topicId = "t1"),
        )
        assertEquals("Design", ChatTopicNotificationPolicy.topicTitleForMessage(message, data))
        assertEquals(
            ChatTopicNotificationContext(topicId = "t1", title = "Design"),
            ChatTopicNotificationPolicy.resolveForMessage(message, data),
        )
    }

    @Test
    fun `local assignment map resolves the topic when meta has no topic id`() {
        val message = Message(id = "m2", chatId = "g1", senderId = "u1", content = "hello")
        assertEquals("Design", ChatTopicNotificationPolicy.topicTitleForMessage(message, data))
        assertEquals(
            ChatTopicNotificationContext(topicId = "t1", title = "Design"),
            ChatTopicNotificationPolicy.resolveForMessage(message, data),
        )
    }

    @Test
    fun `unknown blank or missing topic resolves to null`() {
        val unknown = Message(
            id = "m4",
            chatId = "g1",
            senderId = "u1",
            content = "hello",
            meta = MessageMeta(topicId = "missing"),
        )
        assertEquals(null, ChatTopicNotificationPolicy.topicTitleForMessage(unknown, data))
        assertEquals(
            ChatTopicNotificationContext(topicId = "missing", title = null),
            ChatTopicNotificationPolicy.resolveForMessage(unknown, data),
        )
        assertEquals(null, ChatTopicNotificationPolicy.topicTitleForMessage(
            Message(id = "m3", chatId = "g1", senderId = "u1", content = "hello"),
            data,
        ))
        assertEquals(
            ChatTopicNotificationContext(topicId = "t2", title = null),
            ChatTopicNotificationPolicy.resolveForMessage(
                Message(id = "m3", chatId = "g1", senderId = "u1", content = "hello"),
                data,
            ),
        )
        assertNull(ChatTopicNotificationPolicy.topicTitleForMessage(
            Message(id = "m5", chatId = "g1", senderId = "u1", content = "hello"),
            ChatTopicStoreData(),
        ))
        assertNull(
            ChatTopicNotificationPolicy.resolveForMessage(
                Message(id = "m-stale", chatId = "g1", senderId = "u1", content = "hello"),
                data.copy(messageTopicIds = mapOf("m-stale" to "deleted-topic")),
            ),
        )
    }

    @Test
    fun `reply chain inherits topic context and terminates safely on cycles`() {
        val root = Message(
            id = "m-root",
            chatId = "g1",
            senderId = "u1",
            content = "root",
            meta = MessageMeta(topicId = "t1"),
        )
        val middle = Message(
            id = "m-mid",
            chatId = "g1",
            senderId = "u2",
            content = "mid",
            meta = MessageMeta(replyToId = "m-root"),
        )
        val leaf = Message(
            id = "m-leaf",
            chatId = "g1",
            senderId = "u3",
            content = "leaf",
            meta = MessageMeta(replyToId = "m-mid"),
        )
        assertEquals(
            ChatTopicNotificationContext(topicId = "t1", title = "Design"),
            ChatTopicNotificationPolicy.resolveForMessage(
                message = leaf,
                data = data,
                messagesById = mapOf(root.id to root, middle.id to middle),
            ),
        )

        val cycleA = Message(id = "a", chatId = "g1", senderId = "u1", content = "a", meta = MessageMeta(replyToId = "b"))
        val cycleB = Message(id = "b", chatId = "g1", senderId = "u2", content = "b", meta = MessageMeta(replyToId = "a"))
        assertNull(
            ChatTopicNotificationPolicy.resolveForMessage(
                message = cycleA,
                data = data,
                messagesById = mapOf(cycleA.id to cycleA, cycleB.id to cycleB),
            ),
        )
    }
}
