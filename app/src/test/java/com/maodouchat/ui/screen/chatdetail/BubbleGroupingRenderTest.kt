package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.component.BubbleReplyQuoteBlock
import com.maodouchat.ui.component.rememberBubblePaletteColors
import com.maodouchat.ui.component.bubbleShapeFor
import com.maodouchat.ui.component.bubbleVerticalPaddingFor
import com.maodouchat.ui.theme.BUBBLE_SHAPE_DEFAULT
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 连发分组、引用块与失败状态的渲染回归。
 *
 * 圆角口径：组首上沿、组尾下沿 15dp；组内同侧贴近角 6dp（Murexide 18/4.5 取整到
 * MaodouDesign.Radius.xs）。间距口径：组内 0dp，跨组 4dp（上下各 2dp）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class BubbleGroupingRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun message(id: String, timestamp: Long, sender: String = "u2"): Message =
        Message(
            id = id,
            chatId = "c1",
            senderId = sender,
            content = id,
            type = MessageType.TEXT,
            timestamp = timestamp,
            status = MessageStatus.SENT,
        )

    private fun CornerSize.px(): Float = toPx(Size(100f, 100f), Density(1f))

    @Test
    fun `three consecutive messages only keep outer corners large`() {
        val first = BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = false)
        val middle = BubbleGroupPosition(isFirstInGroup = false, isLastInGroup = false)
        val last = BubbleGroupPosition(isFirstInGroup = false, isLastInGroup = true)

        val firstShape = bubbleShapeFor(BUBBLE_SHAPE_DEFAULT.received, isOwnMessage = false, groupPosition = first) as RoundedCornerShape
        assertEquals(15f, firstShape.topStart.px(), 0f)
        assertEquals(6f, firstShape.bottomStart.px(), 0f)

        val middleShape = bubbleShapeFor(BUBBLE_SHAPE_DEFAULT.received, isOwnMessage = false, groupPosition = middle) as RoundedCornerShape
        assertEquals(6f, middleShape.topStart.px(), 0f)
        assertEquals(6f, middleShape.bottomStart.px(), 0f)

        val lastShape = bubbleShapeFor(BUBBLE_SHAPE_DEFAULT.received, isOwnMessage = false, groupPosition = last) as RoundedCornerShape
        assertEquals(6f, lastShape.topStart.px(), 0f)
        assertEquals(15f, lastShape.bottomStart.px(), 0f)
    }

    @Test
    fun `two minute gap breaks the group and same day keeps it`() {
        val a = message("a", timestamp = 1_000L)
        val b = message("b", timestamp = 1_000L + 119_999L)
        val c = message("c", timestamp = b.timestamp + 120_000L)

        val ab = BubbleGroupingPolicy.position(b, previous = a, next = null)
        assertTrue("2 分钟内应连发", !ab.isFirstInGroup)

        val bc = BubbleGroupingPolicy.position(c, previous = b, next = null)
        assertTrue("跨 2 分钟必须断开", bc.isFirstInGroup)

        val nextDay = message("d", timestamp = c.timestamp + 24L * 60L * 60L * 1000L)
        assertTrue(
            "跨天必须断开",
            BubbleGroupingPolicy.position(nextDay, previous = c, next = null).isFirstInGroup,
        )
    }

    @Test
    fun `reply message starts a new group and closes the previous one`() {
        val first = message("a", timestamp = 1_000L)
        val reply = message("b", timestamp = 2_000L).copy(meta = MessageMeta(replyToId = "a"))

        val replyPosition = BubbleGroupingPolicy.position(reply, previous = first, next = null)
        assertTrue("回复首条必须从新组开始", replyPosition.isFirstInGroup)

        val firstPosition = BubbleGroupingPolicy.position(first, previous = null, next = reply)
        assertTrue("回复消息之前那条必须是组尾", firstPosition.isLastInGroup)
    }

    @Test
    fun `reply quote shows sender name and clamps preview to two lines`() {
        val longPreview = "这是一段很长的引用摘要，用来验证最多只显示两行，超出部分被省略。" +
            "再加一段确保它一定超过两行，不能把整段原文撑进气泡。"
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                BubbleReplyQuoteBlock(
                    quotedSender = "Alice",
                    quotedPreview = longPreview,
                    isOwnMessage = false,
                    tokens = rememberBubblePaletteColors(isOwnMessage = false),
                    onClick = {},
                )
            }
        }
        compose.onNodeWithText("Alice", useUnmergedTree = true).assertExists()
        val height = compose.onNodeWithText(longPreview, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height
        val maxTwoLines = with(compose.density) { 40.dp.toPx() }
        assertTrue("引用摘要渲染高度 $height 超过两行上限 $maxTwoLines", height <= maxTwoLines)
    }

    @Test
    fun `failed status icon exists and click retries the message`() {
        var retries = 0
        val failed = message("failed", timestamp = 1_000L, sender = "u1")
            .copy(status = MessageStatus.FAILED)
        val failedLabel = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.message_status_failed)

        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChatMessageRow(
                    state = rowState(failed, isOwn = true),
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
                    onLongPress = { retries++ },
                )
            }
        }
        compose.onNodeWithContentDescription(failedLabel).assertExists()
        compose.onNodeWithContentDescription(failedLabel).performClick()
        assertEquals("失败图标必须可点击重试", 1, retries)
    }

    @Test
    fun `consecutive bubbles are flush and group boundary adds four dp`() {
        val first = bubbleVerticalPaddingFor(BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = false))
        val middle = bubbleVerticalPaddingFor(BubbleGroupPosition(isFirstInGroup = false, isLastInGroup = false))
        val last = bubbleVerticalPaddingFor(BubbleGroupPosition(isFirstInGroup = false, isLastInGroup = true))
        val nextGroup = bubbleVerticalPaddingFor(BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = true))

        assertEquals("组首上沿 2dp", 2.dp, first.top)
        assertEquals("组内下沿 0dp", 0.dp, first.bottom)
        assertEquals("组内上下 0dp", 0.dp, middle.top)
        assertEquals("组内上下 0dp", 0.dp, middle.bottom)
        assertEquals("组尾上沿 0dp", 0.dp, last.top)
        assertEquals("组尾下沿 2dp", 2.dp, last.bottom)
        assertEquals(
            "跨组间距必须是 4dp（上下各 2dp）",
            4.dp,
            last.bottom + nextGroup.top,
        )
    }

    private fun rowState(message: Message, isOwn: Boolean) = ChatMessageRowState(
        message = message,
        isOwn = isOwn,
        showAvatar = true,
        showSenderName = true,
        isGroupEdge = true,
        senderName = "Alice",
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
        isGroupChat = false,
    )
}
