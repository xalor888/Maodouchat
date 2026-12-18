package com.maodouchat.ui.screen.chatdetail

import android.content.Intent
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * P0-02 回归：密聊复制旁路。
 *
 * - 语音转写：消息面板里的「复制转写文字」在密聊 + `SECRET_COPY_BLOCK` 下不得出现；
 *   普通会话仍可复制（防过度拦截）。
 * - 纯文本分享：1.97 的「分享」入口必须先把 wire envelope 过
 *   `WireEnvelopePreviewPolicy.redactedIfWire`，不得把原始密文 JSON 交给系统分享。
 * - 时间线气泡的转写复制与星标长按复制：接线必须咨询 `SECRET_COPY_BLOCK`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ChatDetailSecretCopyP0Test {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun actionSheet(message: Message, secretChat: Boolean, transcript: String? = null) {
        val context = compose.activity
        compose.setContent {
            MaterialTheme {
                // 生产里这组按钮位于可滚动面板内；测试同样给一个滚动容器，点击前先 scrollTo。
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ChatDetailMessageCopyActions(
                        message = message,
                        state = ChatDetailUiState(currentUserId = "u1", isSecretChat = secretChat),
                        context = context,
                        senderName = "Arthur",
                        voiceTranscript = transcript,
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
    fun `secret chat voice transcript copy entry is not offered`() {
        actionSheet(
            message = voiceMessage(),
            secretChat = true,
            transcript = "这是密聊语音转写",
        )

        val transcriptLabel = compose.activity.getString(R.string.chat_copy_transcript)
        assertTrue(
            "密聊 + SECRET_COPY_BLOCK 不得提供「复制转写文字」入口",
            compose.onAllNodesWithText(transcriptLabel).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `normal chat voice transcript still copies`() {
        val transcript = "普通会话转写"
        actionSheet(
            message = voiceMessage(),
            secretChat = false,
            transcript = transcript,
        )

        val transcriptLabel = compose.activity.getString(R.string.chat_copy_transcript)
        compose.onNodeWithText(transcriptLabel).performScrollTo().performClick()
        compose.waitForIdle()

        val clipboard = compose.activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        assertEquals(transcript, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun `plain text share redacts wire envelope before leaving the app`() {
        val wireEnvelope = """{"ciphertext":"c2VjcmV0","senderDeviceId":1}"""
        actionSheet(
            message = Message(
                id = "m-share",
                chatId = "normal-chat",
                senderId = "u2",
                content = wireEnvelope,
                type = MessageType.TEXT,
            ),
            secretChat = false,
        )

        val shareLabel = compose.activity.getString(R.string.chat_share_message)
        compose.onNodeWithText(shareLabel).performScrollTo().performClick()
        compose.waitForIdle()

        val chooser = shadowOf(compose.activity).nextStartedActivity
        assertTrue("分享入口应启动系统 chooser", chooser != null)
        @Suppress("DEPRECATION")
        val inner = chooser!!.getParcelableExtra(Intent.EXTRA_INTENT) as Intent?
        val sharedText = inner?.getStringExtra(Intent.EXTRA_TEXT)
        assertEquals(
            "wire envelope 必须先 redactedIfWire 再分享，不能把密文 JSON 交给外部应用",
            compose.activity.getString(R.string.chat_decrypt_failed),
            sharedText,
        )
        assertFalse("密文 JSON 不得原样出现在分享内容里", sharedText == wireEnvelope)
    }

    @Test
    fun `copy policy blocks only secret chats with the runtime flag on`() {
        assertFalse(SecretChatUiPrivacyPolicy.canCopyContent(isSecretChat = true, copyBlockEnabled = true))
        assertTrue(SecretChatUiPrivacyPolicy.canCopyContent(isSecretChat = true, copyBlockEnabled = false))
        assertTrue(SecretChatUiPrivacyPolicy.canCopyContent(isSecretChat = false, copyBlockEnabled = true))
    }

    @Test
    fun `timeline transcript copy is wired through the secret copy gate`() {
        val source = File(
            repoRoot,
            "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineSection.kt",
        ).readText()
        assertTrue(
            "时间线气泡的转写复制必须先过 SecretChatUiPrivacyPolicy.canCopyContent",
            source.contains("SecretChatUiPrivacyPolicy.canCopyContent"),
        )
    }

    @Test
    fun `starred long press copy is wired through the secret copy gate`() {
        val source = File(
            repoRoot,
            "app/src/main/java/com/maodouchat/ui/screen/chatdetail/StarredMessagesScreen.kt",
        ).readText()
        assertTrue(
            "星标消息长按复制必须先过 SecretChatUiPrivacyPolicy.canCopyContent",
            source.contains("SecretChatUiPrivacyPolicy.canCopyContent"),
        )
    }

    private fun voiceMessage() = Message(
        id = "m-voice",
        chatId = "secret-chat",
        senderId = "u2",
        content = "file:///tmp/voice.m4a",
        type = MessageType.VOICE,
    )
}
