package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 频道阅读数渲染与快照映射回归：
 * - `channelViewCount == null` 不渲染阅读数文本；
 * - `channelViewCount == N`（他人/自己消息）渲染 `R.plurals.channel_views_count`（如 "42 views" / "42 次浏览"）；
 * - `ChatDetailTimelineRowInputs.from(...)` 正确透传 `isChannelChat` 与 `channelViewCounts`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ChannelViewRenderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun message(id: String = "m1", sender: String = "u2") = Message(
        id = id,
        chatId = "ch-1",
        senderId = sender,
        content = "channel post",
        type = MessageType.TEXT,
        timestamp = 1L,
        status = MessageStatus.SENT,
    )

    private fun rowState(
        message: Message,
        isOwn: Boolean,
        channelViewCount: Long?,
    ) = ChatMessageRowState(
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
        channelViewCount = channelViewCount,
    )

    private fun renderRow(message: Message, isOwn: Boolean, channelViewCount: Long?) {
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChatMessageRow(
                    state = rowState(message, isOwn, channelViewCount),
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
    fun `channel message with null view count renders no views label`() {
        renderRow(message(), isOwn = false, channelViewCount = null)
        val label = context.resources.getQuantityString(R.plurals.channel_views_count, 42, 42L)
        compose.onAllNodesWithText(label).assertCountEquals(0)
    }

    @Test
    fun `channel message shows formatted view count for subscriber`() {
        renderRow(message(), isOwn = false, channelViewCount = 42L)
        val expected = context.resources.getQuantityString(R.plurals.channel_views_count, 42, 42L)
        compose.onNodeWithText(expected).assertExists()
    }

    @Test
    fun `channel message shows formatted view count for owner post`() {
        renderRow(message(sender = "u1"), isOwn = true, channelViewCount = 128L)
        val expected = context.resources.getQuantityString(R.plurals.channel_views_count, 128, 128L)
        compose.onNodeWithText(expected).assertExists()
    }

    @Test
    fun `timeline row inputs forward isChannelChat and channelViewCounts`() {
        val directState = ChatDetailUiState(
            chat = Chat(id = "d1", isGroup = false, chatType = "DIRECT"),
            channelViewCounts = mapOf("m1" to 5L),
        )
        val directInputs = ChatDetailTimelineRowInputs.from(
            state = directState,
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = emptyMap(),
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
        )
        assertFalse(directInputs.isChannelChat)
        assertEquals(mapOf("m1" to 5L), directInputs.channelViewCounts)

        val channelState = ChatDetailUiState(
            chat = Chat(id = "ch-1", isGroup = true, chatType = "CHANNEL"),
            channelViewCounts = mapOf("m1" to 42L),
        )
        val channelInputs = ChatDetailTimelineRowInputs.from(
            state = channelState,
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = emptyMap(),
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
        )
        assertTrue(channelInputs.isChannelChat)
        assertEquals(mapOf("m1" to 42L), channelInputs.channelViewCounts)
    }
}
