package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.core.model.MessageType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatMessageRowModelsTest {

    @Test
    fun chatMessageRowStateCarriesMessageAndSelection() {
        val message = Message("m", "chat", "u", "hi", MessageType.TEXT, 1)
        val state = ChatMessageRowState(
            message = message, isOwn = true, showAvatar = true,
            senderName = "me", replyToPreview = null, isSearchHit = false,
            animateEntry = false, isAnimatingRemoval = false, isSelected = true,
            selectionMode = true, currentUserId = "u", isVoiceTranscribing = false,
            isTranslating = false, fileTransferProgress = null, fileTransferState = null,
            fileTransferError = null, mediaDownloadFailed = false, safetyWarning = null,
        )
        assertEquals(message, state.message)
        assertTrue(state.isSelected)
        assertTrue(state.selectionMode)
        assertEquals(null, state.groupReadCount)
        assertEquals(null, state.channelViewCount)
        assertTrue(state.pluginBadges.isEmpty())

        val withViews = state.copy(channelViewCount = 19L)
        assertEquals(19L, withViews.channelViewCount)

        val badge = MessagePluginBadge(id = "ui.demo:r1", text = "Pinned", color = 0xFFFFCC00.toInt())
        val withBadges = state.copy(pluginBadges = listOf(badge))
        assertEquals(listOf(badge), withBadges.pluginBadges)
    }
}
