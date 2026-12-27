package com.maodouchat.ui.screen.chatdetail

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ChannelPostSignatureRenderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun message(id: String = "m1", sender: String = "u2") = Message(
        id = id,
        chatId = "ch-1",
        senderId = sender,
        content = "channel broadcast",
        type = MessageType.TEXT,
        timestamp = 1L,
        status = MessageStatus.SENT,
    )

    private fun renderRow(message: Message, isOwn: Boolean, signature: String?) {
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChatMessageRow(
                    state = ChatMessageRowState(
                        message = message,
                        isOwn = isOwn,
                        showAvatar = true,
                        showSenderName = true,
                        isGroupEdge = true,
                        senderName = "Channel Owner",
                        replyToPreview = null,
                        isSearchHit = false,
                        animateEntry = false,
                        isAnimatingRemoval = false,
                        isSelected = false,
                        selectionMode = false,
                        currentUserId = "u1",
                        isVoiceTranscribing = false,
                        isTranslating = false,
                        fileTransferProgress = null,
                        fileTransferState = null,
                        fileTransferError = null,
                        mediaDownloadFailed = false,
                        safetyWarning = null,
                        isGroupChat = true,
                        channelPostSignature = signature,
                    ),
                    groupPosition = BubbleGroupPosition.Solo,
                    onImageClick = {},
                    onVideoClick = {},
                    onReply = {},
                    onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> },
                    onFileClick = {},
                    onPauseFileTransfer = {},
                    onResumeFileTransfer = {},
                    onCancelFileTransfer = {},
                    onRequestMediaAttachment = {},
                    onDismissSafety = null,
                    onQuickReaction = {},
                    onToggleSelection = {},
                    onLongPress = {},
                )
            }
        }
    }

    @Test
    fun `null signature renders no signature footnote`() {
        renderRow(message(), isOwn = false, signature = null)
        compose.onAllNodesWithText("Alice · Owner").assertCountEquals(0)
    }

    @Test
    fun `incoming channel post renders author signature`() {
        renderRow(message(), isOwn = false, signature = "Alice · Owner")
        compose.onNodeWithText("Alice · Owner").assertExists()
    }

    @Test
    fun `own channel post renders author signature`() {
        renderRow(message(sender = "u1"), isOwn = true, signature = "Bob · Admin")
        compose.onNodeWithText("Bob · Admin").assertExists()
    }

    @Test
    fun `timeline row inputs forward signature preferences`() {
        val inputs = ChatDetailTimelineRowInputs.from(
            state = ChatDetailUiState(chat = Chat(id = "ch-1", isGroup = true, chatType = "CHANNEL")),
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = emptyMap(),
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
            channelSignMessages = true,
            channelIncludeCustomTitle = false,
        )
        assertTrue(inputs.channelSignMessages)
        assertFalse(inputs.channelIncludeCustomTitle)
    }
}
