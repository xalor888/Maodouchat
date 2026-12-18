package com.maodouchat.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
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
 * P1-UI-09 回归：阅后即焚视频打开并清除本地文件后，锁定态不得再触发一次附件下载。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class MediaVideoViewOnceDownloadTest {

    @get:Rule
    val compose = createComposeRule()

    private val message = Message(
        id = "m-view-once",
        chatId = "c1",
        senderId = "sender",
        content = "maodou-attachment://att-view-once",
        type = MessageType.VIDEO,
        status = MessageStatus.READ,
    )

    private fun presentation(viewOnceOpened: Boolean) = MessagePresentation(
        id = message.id,
        chatId = message.chatId,
        senderId = message.senderId,
        type = MessageType.VIDEO,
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
        attachment = AttachmentPresentation(
            uri = message.content,
            attachmentId = "att-view-once",
            viewOnce = true,
            viewOnceOpened = viewOnceOpened,
            spoiler = false,
            spoilerRevealed = false,
        ),
        file = null,
        requiresDecryptPlaceholder = false,
    )

    private fun render(viewOnceOpened: Boolean, requested: MutableList<String>) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                    VideoBubble(
                        message = message,
                        presentation = presentation(viewOnceOpened),
                        isOwnMessage = false,
                        modifier = Modifier,
                        showAvatar = false,
                        onRequestAttachment = { requested += it },
                        currentUserId = "viewer",
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `opened view once video stays locked and never requests another download`() {
        val requested = mutableListOf<String>()

        render(viewOnceOpened = true, requested = requested)

        val expected = ApplicationProvider.getApplicationContext<android.app.Application>()
            .getString(R.string.view_once_viewed)
        compose.onNodeWithText(expected).assertIsDisplayed()
        assertEquals("已打开的阅后即焚视频不得再次请求附件下载", 0, requested.size)
    }

    @Test
    fun `unopened view once video still requests its first download`() {
        val requested = mutableListOf<String>()

        render(viewOnceOpened = false, requested = requested)

        compose.waitUntil(5_000) { requested.isNotEmpty() }
        assertEquals(listOf(message.id), requested)
    }

    @Test
    fun `opening a view once video stops further downloads after the local file is destroyed`() {
        val requested = mutableListOf<String>()
        var opened by mutableStateOf(false)

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                    VideoBubble(
                        message = message,
                        presentation = presentation(opened),
                        isOwnMessage = false,
                        modifier = Modifier,
                        showAvatar = false,
                        onRequestAttachment = { requested += it },
                        currentUserId = "viewer",
                    )
                }
            }
        }
        compose.waitUntil(5_000) { requested.isNotEmpty() }
        assertEquals("首次下载应发生一次", listOf(message.id), requested)

        opened = true
        compose.waitForIdle()

        assertEquals("已打开并销毁后不得因重组再次请求下载", listOf(message.id), requested)
    }
}
