package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ChatDetailComposerGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `composer input grows to at most six lines`() {
        val longText = (1..12).joinToString("\n") { "line $it" }
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(320.dp)) {
                    ChatDetailComposerInput(
                        value = longText,
                        onValueChange = {},
                        isSending = false,
                        onSend = {},
                    )
                }
            }
        }
        val height = compose
            .onNodeWithContentDescription(context.getString(R.string.chat_message_placeholder), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .let { it.bottom - it.top }
        assertTrue("输入框应至少两行高，实测 $height", height > 36.dp)
        assertTrue("输入框最多 6 行，实测 $height", height <= 144.dp)
    }

    @Test
    fun `empty composer shows mic and text composer shows send`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    ChatDetailVoiceAndSendBar(
                        isRecording = false,
                        canSend = false,
                        silentSend = false,
                        isSending = false,
                        attachmentsEnabled = true,
                        disabledMessage = "",
                        holdCancelArmed = false,
                        cancelThresholdPx = 56f,
                        onHoldCancelArmedChange = {},
                        onRecordStart = {},
                        onRecordStop = {},
                        onRecordCancel = {},
                        onSend = {},
                        onScheduleSend = {},
                    )
                    ChatDetailVoiceAndSendBar(
                        isRecording = false,
                        canSend = true,
                        silentSend = false,
                        isSending = false,
                        attachmentsEnabled = true,
                        disabledMessage = "",
                        holdCancelArmed = false,
                        cancelThresholdPx = 56f,
                        onHoldCancelArmedChange = {},
                        onRecordStart = {},
                        onRecordStop = {},
                        onRecordCancel = {},
                        onSend = {},
                        onScheduleSend = {},
                    )
                }
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.chat_hold_to_talk)).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_send)).assertExists()
    }

    @Test
    fun `attach panel exposes eight grid entries`() {
        compose.setContent {
            MaterialTheme {
                ChatDetailAttachMenu(
                    visible = true,
                    isGroup = false,
                    isChannel = false,
                    aiEnabled = false,
                    attachmentsEnabled = true,
                    value = "hello",
                    onScheduleSend = {},
                    disabledMessage = "",
                    onSendImage = {},
                    onSendViewOnceImage = {},
                    onSendSpoilerImage = {},
                    onPasteFromClipboard = {},
                    onSendVideo = {},
                    onSendFile = {},
                    onSendCamera = {},
                    onSendGif = {},
                    onSendSticker = {},
                    onSendLocation = {},
                    onSendLiveLocation = {},
                    onSendNudge = {},
                    onRecordStart = {},
                    isAiWorking = false,
                    onLoadForwardTargets = {},
                    isUpdatingAiSetting = false,
                    silentSend = false,
                    onToggleSilentSend = {},
                    onOpenAiMenu = {},
                    onOpenQuickPhrases = {},
                    onOpenContactCardPicker = {},
                    onDismiss = {},
                )
            }
        }
        compose.onAllNodesWithTag(ChatAttachItemTestTag, useUnmergedTree = true).assertCountEquals(8)
    }
}
