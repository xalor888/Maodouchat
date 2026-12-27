package com.maodouchat.domain.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatListLayoutPolicyTest {

    @Test
    fun `default layout is two-line with 70dp row height and single-line preview`() {
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutMode.DEFAULT)
        assertFalse(ChatListLayoutMode.TWO_LINE.isThreeLines)
        assertEquals(1, ChatListLayoutPolicy.previewMaxLines(ChatListLayoutMode.TWO_LINE))
        assertEquals(1, ChatListLayoutMode.TWO_LINE.previewMaxLines)
        assertEquals(70, ChatListLayoutPolicy.rowHeightDp(ChatListLayoutMode.TWO_LINE))
    }

    @Test
    fun `three-line layout uses 76dp row height and two-line preview`() {
        assertTrue(ChatListLayoutMode.THREE_LINE.isThreeLines)
        assertEquals(2, ChatListLayoutPolicy.previewMaxLines(ChatListLayoutMode.THREE_LINE))
        assertEquals(2, ChatListLayoutMode.THREE_LINE.previewMaxLines)
        assertEquals(76, ChatListLayoutPolicy.rowHeightDp(ChatListLayoutMode.THREE_LINE))
    }

    @Test
    fun `every persisted id round-trips and unknown falls back to two-line`() {
        ChatListLayoutMode.entries.forEach { mode ->
            assertEquals(mode, ChatListLayoutMode.fromId(mode.id))
            assertEquals(mode, ChatListLayoutPolicy.resolve(mode.id))
        }
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutMode.fromId(null))
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutMode.fromId(""))
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutMode.fromId("compact"))
    }

    @Test
    fun `fromThreeLinesEnabled maps boolean cleanly`() {
        assertEquals(ChatListLayoutMode.THREE_LINE, ChatListLayoutMode.fromThreeLinesEnabled(true))
        assertEquals(ChatListLayoutMode.TWO_LINE, ChatListLayoutMode.fromThreeLinesEnabled(false))
    }
}
