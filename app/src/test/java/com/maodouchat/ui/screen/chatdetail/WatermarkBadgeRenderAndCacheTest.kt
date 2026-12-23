package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.ui.theme.MotionSettings
import com.maodouchat.watermark.InboundTextWatermarkInspector
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.OutboundTextWatermarkPolicy
import com.maodouchat.watermark.WatermarkInspection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 接收侧 `mw/1` 文本水印徽标 UI 接线回归：
 * - `computeWatermarkBadges` 仅对 TEXT/MARKDOWN 且非密文信封/解密占位的消息验签；
 * - `ChatDetailTimelineRowInputs.from(...)` 透传 `watermarkBadges`；
 * - `ChatMessageRow` 在无徽标时不渲染，有徽标时渲染并在点击后打开包含发送方/keyId/诚实说明的 `MaodouDialog`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class WatermarkBadgeRenderAndCacheTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val keyA = ByteArray(32) { i -> (i + 7).toByte() }
    private val ts = 1_766_359_500_000L

    private fun embed(body: String, type: MessageType = MessageType.TEXT): String =
        OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { keyA },
            keyId = "w1-senderA",
            clock = { ts },
        ).embed(body, type, "alice")

    private fun message(
        id: String,
        type: MessageType = MessageType.TEXT,
        content: String,
        sender: String = "alice",
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = sender,
        content = content,
        type = type,
        timestamp = ts,
        status = MessageStatus.SENT,
    )

    private fun rowState(msg: Message) = ChatMessageRowState(
        message = msg,
        isOwn = false,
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
        currentUserId = "me",
        isVoiceTranscribing = false,
        isTranslating = false,
        fileTransferProgress = null,
        fileTransferState = null,
        fileTransferError = null,
        mediaDownloadFailed = false,
        safetyWarning = null,
        isGroupChat = false,
        groupReadCount = null,
        memberRole = null,
        secretChatId = null,
        waitingForDevice = false,
    )

    @Test
    fun `computeWatermarkBadges filters non-text, wire envelope, and decrypt placeholders`() {
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid -> if (kid == "w1-senderA") keyA else null },
        )
        val validText = embed("正常带水印文本", MessageType.TEXT)
        val validMd = embed("**Markdown** 水印", MessageType.MARKDOWN)
        val wireEnvelope = """{"senderDeviceId":1,"payloadType":"TEXT","entries":[{"ciphertext":"abc"}]}"""
        val watermarkedWireEnvelope = embed(wireEnvelope, MessageType.TEXT)
        val messages = listOf(
            message(id = "m-text", type = MessageType.TEXT, content = validText),
            message(id = "m-md", type = MessageType.MARKDOWN, content = validMd),
            message(id = "m-img", type = MessageType.IMAGE, content = validText),
            message(id = "m-wire", type = MessageType.TEXT, content = watermarkedWireEnvelope),
            message(id = "m-placeholder", type = MessageType.TEXT, content = "[无法解密的消息]"),
            message(id = "m-plain", type = MessageType.TEXT, content = "无水印纯文本"),
        )

        val result = computeWatermarkBadges(messages, resolver)
        val expected = WatermarkInspection(senderId = "alice", timestampMs = ts, keyId = "w1-senderA")
        assertEquals(mapOf("m-text" to expected, "m-md" to expected), result)
    }

    @Test
    fun `timeline row inputs forwards watermarkBadges map`() {
        val ui = WatermarkInspection(senderId = "alice", timestampMs = ts, keyId = "w1-senderA")
            .toWatermarkBadgeUi()
        val inputs = ChatDetailTimelineRowInputs.from(
            state = ChatDetailUiState(currentUserId = "me"),
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = emptyMap(),
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
            watermarkBadges = mapOf("m-1" to ui),
        )
        assertEquals("w1-sen", inputs.watermarkBadges["m-1"]?.keyIdShort)
        assertTrue(inputs.watermarkBadges["missing"] == null)
    }

    @Test
    fun `row omits badge when null and opens detail dialog on click when present`() {
        val badgeLabel = context.getString(R.string.watermark_badge_label)
        val detailTitle = context.getString(R.string.watermark_badge_detail_title)
        val honestNote = context.getString(R.string.watermark_badge_honest_note)
        val badge = WatermarkInspection(senderId = "alice", timestampMs = ts, keyId = "w1-senderA")
            .toWatermarkBadgeUi()

        var detail by mutableStateOf<WatermarkBadgeUi?>(null)
        var currentBadge by mutableStateOf<WatermarkBadgeUi?>(null)

        compose.setContent {
            MaodouchatTheme {
                CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                    ChatMessageRow(
                        state = rowState(message(id = "m1", content = "hello")),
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
                        watermarkBadge = currentBadge,
                        onWatermarkBadgeClick = { detail = it },
                    )
                    detail?.let { selected ->
                        ChatDetailWatermarkBadgeDialog(
                            badge = selected,
                            onDismiss = { detail = null },
                        )
                    }
                }
            }
        }

        // Default null -> zero badge rendered.
        compose.onAllNodesWithText(badgeLabel).assertCountEquals(0)

        // Present badge -> visible, clickable, opens detail dialog.
        compose.runOnIdle { currentBadge = badge }
        // B5：徽标的 contentDescription 现在含签名结论（如「可验证溯源水印 仅密钥校验」），
        // 因此按前缀匹配，而不是要求等于 label——这是有意的语义变更（读屏应播报信任等级）。
        compose.onNode(
            hasContentDescription(badgeLabel, substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed().performClick()
        compose.onNodeWithText(detailTitle).assertIsDisplayed()
        compose.onNodeWithText("alice").assertIsDisplayed()
        compose.onNodeWithText("w1-senderA").assertIsDisplayed()
        compose.onNodeWithText(honestNote).assertIsDisplayed()
    }
}
