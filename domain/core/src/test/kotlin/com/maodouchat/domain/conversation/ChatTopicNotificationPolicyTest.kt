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
    }

    @Test
    fun `local assignment map resolves the topic when meta has no topic id`() {
        val message = Message(id = "m2", chatId = "g1", senderId = "u1", content = "hello")
        assertEquals("Design", ChatTopicNotificationPolicy.topicTitleForMessage(message, data))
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
        assertEquals(null, ChatTopicNotificationPolicy.topicTitleForMessage(
            Message(id = "m3", chatId = "g1", senderId = "u1", content = "hello"),
            data,
        ))
        assertNull(ChatTopicNotificationPolicy.topicTitleForMessage(
            Message(id = "m5", chatId = "g1", senderId = "u1", content = "hello"),
            ChatTopicStoreData(),
        ))
    }
}
