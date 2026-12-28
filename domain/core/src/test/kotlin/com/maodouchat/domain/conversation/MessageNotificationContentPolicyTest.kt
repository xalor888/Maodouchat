package com.maodouchat.domain.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MessageNotificationContentPolicyTest {

    @Test
    fun `direct message keeps the peer as title and no subtitle`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = false,
            groupName = null,
            senderName = "Alice",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
        )

        assertEquals("Alice", content.title)
        assertNull(content.subtitle)
        assertEquals("hello", content.body)
    }

    @Test
    fun `group message uses group name as title and sender as subtitle`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = true,
            groupName = "QA Team",
            senderName = "Bob",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
        )

        assertEquals("QA Team", content.title)
        assertEquals("Bob", content.subtitle)
        assertEquals("Bob: hello", content.body)
    }

    @Test
    fun `blank group name falls back instead of showing the sender as title`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = true,
            groupName = "   ",
            senderName = "Bob",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
        )

        assertEquals("Unnamed group", content.title)
        assertEquals("Bob", content.subtitle)
    }

    @Test
    fun `direct message body is not prefixed with the sender`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = false,
            groupName = null,
            senderName = "Alice",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
        )

        assertEquals("hello", content.body)
    }

    @Test
    fun `group notification appends the topic name to the title`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = true,
            groupName = "QA Team",
            senderName = "Bob",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
            topicName = "Design",
        )

        assertEquals("QA Team · Design", content.title)
        assertEquals("Bob", content.subtitle)
        assertEquals("Bob: hello", content.body)
    }

    @Test
    fun `blank topic does not change the group title`() {
        val content = MessageNotificationContentPolicy.resolve(
            isGroup = true,
            groupName = "QA Team",
            senderName = "Bob",
            fallbackGroupName = "Unnamed group",
            messageBody = "hello",
            topicName = "   ",
        )

        assertEquals("QA Team", content.title)
    }
}
