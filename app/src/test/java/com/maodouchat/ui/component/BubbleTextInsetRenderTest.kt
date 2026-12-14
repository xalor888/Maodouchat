package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 气泡正文内边距的渲染守卫：同样的正文，对方组尾（17+2=19dp）比本人（11+2=13dp）
 * 每侧多 6dp，总宽多 12dp。回退成固定 8dp 时两者等宽，断言立刻红。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class BubbleTextInsetRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val message = Message(
        id = "m1",
        chatId = "c1",
        senderId = "u1",
        content = "hi",
        type = MessageType.TEXT,
        timestamp = 1L,
        status = MessageStatus.SENT,
    )

    private fun presentation(): MessagePresentation = MessagePresentation(
        id = "m1",
        chatId = "c1",
        senderId = "u1",
        type = MessageType.TEXT,
        body = "hi",
        timestamp = 1L,
        status = MessageStatus.SENT,
        editedAt = null,
        starred = false,
        expiresAt = null,
        meta = MessageMetaPresentation(
            mentions = emptyList(),
            forwardedFrom = null,
            voiceTranscript = null,
            voiceDurationMs = null,
            markdown = false,
            aiAssisted = false,
            silent = false,
            inlineKeyboard = emptyList(),
        ),
        reactions = emptyList(),
        location = null,
        attachment = null,
        file = null,
        requiresDecryptPlaceholder = false,
    )

    @Test
    fun `received tail bubble is 12dp wider than own bubble for the same text`() {
        var ownWidth = 0
        var receivedTailWidth = 0
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                Column(modifier = Modifier.width(360.dp)) {
                    TextBubble(
                        message = message,
                        presentation = presentation(),
                        isOwnMessage = true,
                        modifier = Modifier,
                        showAvatar = false,
                        showSenderName = false,
                        isGroupEdge = true,
                        senderName = null,
                        onBoundsMeasured = { _, size -> ownWidth = size.width },
                    )
                    TextBubble(
                        message = message,
                        presentation = presentation(),
                        isOwnMessage = false,
                        modifier = Modifier,
                        showAvatar = false,
                        showSenderName = false,
                        isGroupEdge = true,
                        senderName = null,
                        onBoundsMeasured = { _, size -> receivedTailWidth = size.width },
                    )
                }
            }
        }
        compose.waitForIdle()

        val diff = with(compose.density) { (receivedTailWidth - ownWidth).toDp() }
        assertEquals("对方组尾气泡应比本人气泡宽 12dp（每侧 +6dp），实测 $diff", 12.dp, diff)
    }
}
