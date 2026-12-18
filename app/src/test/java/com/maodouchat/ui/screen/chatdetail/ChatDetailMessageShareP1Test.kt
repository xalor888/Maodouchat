package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * P1-UI-09 回归：分享入口只保留一个，必须经过脱敏与复制门禁，失败要有可见提示。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ChatDetailMessageShareP1Test {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @org.junit.Before
    fun resetFileProviderRootCache() {
        // FileProvider 的 PathStrategy 按 authority 静态缓存；其他测试类先跑时会把
        // 它们的临时 cacheDir 留在缓存里，导致本类的 file:// 媒体分享解析失败。
        val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    private fun textMessage(content: String) = Message(
        id = "m-share",
        chatId = "c1",
        senderId = "u2",
        content = content,
        type = MessageType.TEXT,
    )

    private fun actionSheet(
        message: Message,
        secretChat: Boolean,
        context: android.content.Context = compose.activity,
    ) {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ChatDetailMessageCopyActions(
                        message = message,
                        state = ChatDetailUiState(currentUserId = "u1", isSecretChat = secretChat),
                        context = context,
                        senderName = "Arthur",
                        voiceTranscript = null,
                        displayedTranslation = null,
                        chatCopiedMsg = "copied",
                        chatTranslationCopiedMsg = "translation copied",
                        chatTranscriptCopiedMsg = "transcript copied",
                        chatClipboardMessageLabel = "message",
                        chatClipboardTranslationLabel = "translation",
                        chatClipboardTranscriptLabel = "transcript",
                        onMessageToActions = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `secret chat hides the merged text share entry`() {
        actionSheet(textMessage("secret body"), secretChat = true)

        val mergedShare = compose.activity.getString(R.string.chat_share_message)
        val legacyShare = compose.activity.getString(R.string.chat_share)
        assertTrue(
            "isMessageCopyable=false 时不得出现合并后的文本分享入口",
            compose.onAllNodesWithText(mergedShare).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "密聊不得保留第二个分享入口",
            compose.onAllNodesWithText(legacyShare).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `share failure shows a visible message instead of failing silently`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val throwingContext = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent?) {
                throw ActivityNotFoundException("no share target")
            }

            override fun startActivity(intent: Intent?, options: Bundle?) {
                throw ActivityNotFoundException("no share target")
            }
        }
        actionSheet(textMessage("hello"), secretChat = false, context = throwingContext)

        val shareLabel = compose.activity.getString(R.string.chat_share_message)
        compose.onNodeWithText(shareLabel).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(
            "分享失败必须提示用户，不能静默",
            app.getString(R.string.chat_message_share_failed),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun `wire envelope is redacted before the single text share entry leaves the app`() {
        val wireEnvelope = """{"ciphertext":"c2VjcmV0","senderDeviceId":1}"""
        actionSheet(textMessage(wireEnvelope), secretChat = false)

        val shareLabel = compose.activity.getString(R.string.chat_share_message)
        compose.onNodeWithText(shareLabel).performScrollTo().performClick()
        compose.waitForIdle()

        val chooser = org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity
        assertTrue("分享入口应启动系统 chooser", chooser != null)
        @Suppress("DEPRECATION")
        val inner = chooser!!.getParcelableExtra(Intent.EXTRA_INTENT) as Intent?
        val sharedText = inner?.getStringExtra(Intent.EXTRA_TEXT)
        assertEquals(
            compose.activity.getString(R.string.chat_decrypt_failed),
            sharedText,
        )
        assertFalse(
            "密文 JSON 不得原样分享",
            sharedText == wireEnvelope,
        )
    }

    @Test
    fun `video share exports a content uri and no file uri`() {
        val file = File(compose.activity.cacheDir, "maodouchat_media/p1-ui-09-share.mp4")
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(16) { 1 })
        actionSheet(
            Message(
                id = "m-video-share",
                chatId = "c1",
                senderId = "u2",
                content = Uri.fromFile(file).toString(),
                type = MessageType.VIDEO,
            ),
            secretChat = false,
        )

        val shareLabel = compose.activity.getString(R.string.chat_share_message)
        assertTrue(
            "视频消息也应提供唯一的分享入口（当前被 isMessageCopyable 误挡）",
            compose.onAllNodesWithText(shareLabel).fetchSemanticsNodes().isNotEmpty(),
        )
        compose.onNodeWithText(shareLabel).performScrollTo().performClick()
        compose.waitForIdle()

        val chooser = org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity
        assertTrue("媒体分享必须启动系统 chooser", chooser != null)
        @Suppress("DEPRECATION")
        val inner = chooser!!.getParcelableExtra(Intent.EXTRA_INTENT) as Intent?
        @Suppress("DEPRECATION")
        val stream = inner?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull("媒体分享必须带 EXTRA_STREAM", stream)
        assertNotEquals("媒体分享不得把 file:// 交给 Android 7+", "file", stream!!.scheme)
        assertEquals("content", stream.scheme)
    }

    @Test
    fun `view once media never offers the share entry before it is opened`() {
        assertShareEntryHidden(
            Message(
                id = "m-view-once-image",
                chatId = "c1",
                senderId = "u2",
                content = "file:///tmp/p1-ui-09-view-once.jpg",
                type = MessageType.IMAGE,
                meta = com.maodouchat.core.model.MessageMeta(viewOnce = true),
            ),
        )
    }

    @Test
    fun `opened view once video never offers the share entry after local media is wiped`() {
        assertShareEntryHidden(
            Message(
                id = "m-view-once-video",
                chatId = "c1",
                senderId = "u2",
                content = "maodou-attachment://wiped-view-once",
                type = MessageType.VIDEO,
                meta = com.maodouchat.core.model.MessageMeta(viewOnce = true, viewOnceOpened = true),
            ),
        )
    }

    private fun assertShareEntryHidden(message: Message) {
        actionSheet(message, secretChat = false)

        val shareLabel = compose.activity.getString(R.string.chat_share_message)
        assertTrue(
            "阅后即焚媒体不得通过分享入口绕过销毁语义",
            compose.onAllNodesWithText(shareLabel).fetchSemanticsNodes().isEmpty(),
        )
    }
}
