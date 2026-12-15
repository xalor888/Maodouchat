package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 五种气泡的状态行 + 引用块渲染断言：
 * 每条气泡都渲染统一引用块（作者 + 摘要），并渲染统一状态行的状态图标。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class BubbleChromeRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val sentLabel = ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(R.string.message_status_sent)

    private val quote = ReplyPreview(senderName = "QuoteBob", preview = "quoted preview")

    private fun message(type: MessageType, content: String) = Message(
        id = "m-$type",
        chatId = "c1",
        senderId = "u1",
        content = content,
        type = type,
        timestamp = 1_797_200_000_000L,
        status = MessageStatus.SENT,
    )

    private fun presentation(
        message: Message,
        attachment: AttachmentPresentation? = null,
        file: FilePresentation? = null,
    ) = MessagePresentation(
        id = message.id,
        chatId = message.chatId,
        senderId = message.senderId,
        type = message.type,
        body = message.content,
        timestamp = message.timestamp,
        status = message.status,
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
        attachment = attachment,
        file = file,
        requiresDecryptPlaceholder = false,
    )

    private fun setBubble(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                    Box { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertQuoteAndStatus() {
        compose.onNodeWithText("QuoteBob").assertExists()
        compose.onNodeWithText("quoted preview").assertExists()
        compose.onNodeWithContentDescription(sentLabel).assertExists()
    }

    @Test
    fun textBubbleUsesUnifiedChrome() {
        val m = message(MessageType.TEXT, "hello")
        setBubble {
            TextBubble(
                message = m,
                presentation = presentation(m),
                isOwnMessage = true,
                modifier = Modifier,
                showAvatar = false,
                showSenderName = false,
                isGroupEdge = true,
                senderName = "Alex",
                replyToPreview = quote,
            )
        }
        assertQuoteAndStatus()
    }

    @Test
    fun imageBubbleUsesUnifiedChrome() {
        val m = message(MessageType.IMAGE, "")
        val attachment = AttachmentPresentation("", null, false, false, false, false)
        setBubble {
            ImageBubble(
                message = m,
                presentation = presentation(m, attachment = attachment),
                isOwnMessage = true,
                modifier = Modifier,
                showAvatar = false,
                senderName = "Alex",
                replyToPreview = quote,
            )
        }
        assertQuoteAndStatus()
    }

    @Test
    fun voiceBubbleUsesUnifiedChrome() {
        val m = message(MessageType.VOICE, "content://voice")
        val attachment = AttachmentPresentation("content://voice", null, false, false, false, false)
        setBubble {
            VoiceBubble(
                message = m,
                presentation = presentation(m, attachment = attachment),
                isOwnMessage = true,
                modifier = Modifier,
                showAvatar = false,
                senderName = "Alex",
                replyToPreview = quote,
            )
        }
        assertQuoteAndStatus()
    }

    @Test
    fun stickerBubbleUsesUnifiedChrome() {
        val m = message(MessageType.STICKER, "😀")
        setBubble {
            StickerBubble(
                message = m,
                presentation = presentation(m),
                isOwnMessage = true,
                modifier = Modifier,
                showAvatar = false,
                senderName = "Alex",
                onBoundsMeasured = null,
                currentUserId = "u1",
                replyToPreview = quote,
            )
        }
        assertQuoteAndStatus()
    }

    @Test
    fun fileBubbleUsesUnifiedChrome() {
        val m = message(MessageType.FILE, "content://file")
        val file = FilePresentation("content://file", "doc.pdf", "application/pdf", 1024L)
        setBubble {
            FileMessageRenderer(
                message = m,
                presentation = presentation(m, file = file),
                isOwnMessage = true,
                modifier = Modifier,
                showAvatar = false,
                senderName = "Alex",
                replyToPreview = quote,
            )
        }
        assertQuoteAndStatus()
    }
}
