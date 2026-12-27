package com.maodouchat.domain.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MessageActionOrderPolicyTest {

    @Test
    fun `default order places core telegram actions before extended groups and destructive tail`() {
        val order = MessageActionOrderPolicy.DEFAULT_SHEET_ORDER
        assertEquals(order.size, order.toSet().size)
        val expectedSequence = listOf(
            MessageActionSlot.REPLY,
            MessageActionSlot.VIEW_REPLIES,
            MessageActionSlot.VIEW_IN_TOPIC,
            MessageActionSlot.PIN,
            MessageActionSlot.TRANSLATE,
            MessageActionSlot.EDIT,
            MessageActionSlot.COPY_GROUP,
            MessageActionSlot.MANAGE_GROUP,
            MessageActionSlot.ASSIGN_TOPIC,
            MessageActionSlot.REVOKE,
            MessageActionSlot.REPORT,
            MessageActionSlot.DELETE,
        )
        val positions = expectedSequence.map { order.indexOf(it) }
        assertEquals(positions.sorted(), positions)
        assertTrue(positions.all { it >= 0 })
    }

    @Test
    fun `orderedSheetSlots filters optional slots while keeping fixed ones`() {
        val slots = MessageActionOrderPolicy.orderedSheetSlots(
            canReply = true,
            hasReplies = false,
            showChannelComments = false,
            canPin = false,
            showTranslate = true,
            canEdit = false,
            showAiContextGroup = false,
            canRevoke = false,
            canReport = true,
            hasTopic = true,
            canAssignTopic = true,
        )
        assertEquals(
            listOf(
                MessageActionSlot.SELECT,
                MessageActionSlot.REPLY,
                MessageActionSlot.VIEW_IN_TOPIC,
                MessageActionSlot.TRANSLATE,
                MessageActionSlot.COPY_GROUP,
                MessageActionSlot.MANAGE_GROUP,
                MessageActionSlot.ASSIGN_TOPIC,
                MessageActionSlot.REPORT,
                MessageActionSlot.DELETE,
            ),
            slots,
        )
    }

    @Test
    fun `orderedSheetSlots hides topic slots by default`() {
        val slots = MessageActionOrderPolicy.orderedSheetSlots(
            canReply = true,
            hasReplies = false,
            showChannelComments = false,
            canPin = false,
            showTranslate = false,
            canEdit = false,
            showAiContextGroup = false,
            canRevoke = false,
            canReport = false,
        )
        assertFalse(MessageActionSlot.VIEW_IN_TOPIC in slots)
        assertFalse(MessageActionSlot.ASSIGN_TOPIC in slots)
    }

    @Test
    fun `nonTranslateAiActions strips translate and preserves other ai actions`() {
        assertTrue(
            MessageActionOrderPolicy.nonTranslateAiActions(listOf(MessageAiAction.TRANSLATE)).isEmpty(),
        )
        val mixed = listOf(
            MessageAiAction.TRANSLATE,
            MessageAiAction.TRANSCRIBE,
            MessageAiAction.ANALYZE_IMAGE,
            MessageAiAction.ANALYZE_FILE,
        )
        val filtered = MessageActionOrderPolicy.nonTranslateAiActions(mixed)
        assertFalse(MessageAiAction.TRANSLATE in filtered)
        assertEquals(
            listOf(
                MessageAiAction.TRANSCRIBE,
                MessageAiAction.ANALYZE_IMAGE,
                MessageAiAction.ANALYZE_FILE,
            ),
            filtered,
        )
    }
}
