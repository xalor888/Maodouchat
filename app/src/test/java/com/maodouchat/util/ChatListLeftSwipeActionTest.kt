package com.maodouchat.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatListLeftSwipeActionTest {

    @Test
    fun `telegram options mirror the six swipe gestures`() {
        assertEquals(
            listOf("pin", "read", "archive", "mute", "delete", "folder"),
            ChatListLeftSwipeAction.telegramOptions.map { it.id },
        )
    }

    @Test
    fun `every persisted id round-trips`() {
        ChatListLeftSwipeAction.entries.forEach { action ->
            assertEquals(action, ChatListLeftSwipeAction.fromId(action.id))
        }
    }

    @Test
    fun `unknown or missing id falls back to the default three actions`() {
        assertEquals(ChatListLeftSwipeAction.DEFAULT, ChatListLeftSwipeAction.fromId(null))
        assertEquals(ChatListLeftSwipeAction.DEFAULT, ChatListLeftSwipeAction.fromId(""))
        assertEquals(ChatListLeftSwipeAction.DEFAULT, ChatListLeftSwipeAction.fromId("forward"))
    }
}
