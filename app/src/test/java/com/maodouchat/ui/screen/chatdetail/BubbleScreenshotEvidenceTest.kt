package com.maodouchat.ui.screen.chatdetail

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.component.AttachmentPresentation
import com.maodouchat.ui.component.FileMessageRenderer
import com.maodouchat.ui.component.FilePresentation
import com.maodouchat.ui.component.ImageBubble
import com.maodouchat.ui.component.MessageMetaPresentation
import com.maodouchat.ui.component.MessagePresentation
import com.maodouchat.ui.theme.DarkChatPalette
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalDarkTheme
import com.maodouchat.ui.theme.MaodouDarkScheme
import com.maodouchat.ui.theme.MaodouLightScheme
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PR 证据截图：用真实 Compose 绘制输出 PNG（Robolectric NATIVE 模式）。
 *
 * 设备侧 `68d27120` / `emulator-5558` 在采集时出现 MIUI 跨应用抢占、
 * IME 建议条吞输入和 WebSocket 不断重连，无法稳定复现同一段对话；按任务允许的
 * 「Robolectric 截图 + 数值表」交付，设备阻塞原因见 PR 描述。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BubbleScreenshotEvidenceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        File(requireNotNull(directory), "docs/evidence/bubble-redesign/after")
    }

    private fun message(
        id: String,
        content: String,
        sender: String,
        status: MessageStatus = MessageStatus.READ,
        type: MessageType = MessageType.TEXT,
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = sender,
        content = content,
        type = type,
        timestamp = 1_797_200_000_000L,
        status = status,
    )

    @androidx.compose.runtime.Composable
    private fun BubbleRow(
        message: Message,
        position: BubbleGroupPosition,
        isOwn: Boolean,
        reply: ReplyPreview? = null,
    ) = ChatMessageRow(
        state = ChatMessageRowState(
            message = message,
            isOwn = isOwn,
            showAvatar = true,
            showSenderName = true,
            isGroupEdge = position.isLastInGroup,
            senderName = if (isOwn) "Alex" else "Bob Smith",
            replyToPreview = reply,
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
        ),
        groupPosition = position,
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

    @Test
    fun captureConversationAndStatusStates() {
        val incoming = message("m1", "Hey Alex", "u3")
        val own1 = message("m2", "I'm good", "u1")
        val own2 = message("m3", "How are you?", "u1")
        val own3 = message("m4", "Long time no see", "u1")
        val reply = message("m5", "Re: your last message", "u1")
        val failed = message("m6", "This one failed to send", "u1", MessageStatus.FAILED)

        compose.setContent {
            MaterialTheme(colorScheme = MaodouDarkScheme) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalChatPalette provides DarkChatPalette,
                    LocalDarkTheme provides true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0F172A)),
                    ) {
                        BubbleRow(incoming, BubbleGroupPosition(true, true), isOwn = false)
                        BubbleRow(own1, BubbleGroupPosition(true, false), isOwn = true)
                        BubbleRow(own2, BubbleGroupPosition(false, false), isOwn = true)
                        BubbleRow(own3, BubbleGroupPosition(false, true), isOwn = true)
                        BubbleRow(
                            reply,
                            BubbleGroupPosition(true, true),
                            isOwn = true,
                            reply = ReplyPreview(
                                senderName = "Bob Smith",
                                preview = "Hey Alex, this is a long quoted preview that must clamp to two lines " +
                                    "and never push the bubble wider than the screen.",
                            ),
                        )
                        BubbleRow(failed, BubbleGroupPosition(true, true), isOwn = true)
                    }
                }
            }
        }
        compose.waitForIdle()
        capture("01-conversation.png")
    }

    @Test
    fun captureReplyQuote() {
        compose.setContent {
            MaterialTheme(colorScheme = MaodouDarkScheme) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalChatPalette provides DarkChatPalette,
                    LocalDarkTheme provides true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0F172A)),
                    ) {
                        BubbleRow(
                            message("r1", "Quoted reply", "u1"),
                            BubbleGroupPosition.Solo,
                            isOwn = true,
                            reply = ReplyPreview("Bob Smith", "引用块第二行截断验证：这是一段足够长的原文，超过两行必须省略。"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        capture("02-reply-quote.png")
    }

    @Test
    fun captureImageAndFileBubbles() {
        outputDir.mkdirs()
        val imageFile = File(outputDir, "sample-image.png")
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(56, 189, 248))
        FileOutputStream(imageFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val imageMessage = message("img", "", "u3", type = MessageType.IMAGE)
        val fileMessage = message("file", "", "u1", type = MessageType.FILE)
        val imagePresentation = presentation(
            imageMessage,
            MessageType.IMAGE,
            attachment = AttachmentPresentation(
                uri = imageFile.toURI().toString(),
                attachmentId = null,
                viewOnce = false,
                viewOnceOpened = false,
                spoiler = false,
                spoilerRevealed = false,
            ),
        )
        val filePresentation = presentation(
            fileMessage,
            MessageType.FILE,
            file = FilePresentation(
                uri = "content://demo/report.pdf",
                name = "Maodouchat-bubble-spec.pdf",
                mimeType = "application/pdf",
                sizeBytes = 2_400_000L,
            ),
        )
        compose.setContent {
            MaterialTheme(colorScheme = MaodouDarkScheme) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalChatPalette provides DarkChatPalette,
                    LocalDarkTheme provides true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0F172A)),
                    ) {
                        ImageBubble(
                            message = imageMessage,
                            presentation = imagePresentation,
                            isOwnMessage = false,
                            modifier = Modifier,
                            showAvatar = true,
                            senderName = "Bob Smith",
                        )
                        FileMessageRenderer(
                            message = fileMessage,
                            presentation = filePresentation,
                            isOwnMessage = true,
                            modifier = Modifier,
                            showAvatar = false,
                            senderName = "Alex",
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        capture("03-image-file-bubbles.png")
    }

    @Test
    fun captureLightConversation() {
        compose.setContent {
            MaterialTheme(colorScheme = MaodouLightScheme) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalChatPalette provides LightChatPalette,
                    LocalDarkTheme provides false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFFF2F4F7)),
                    ) {
                        BubbleRow(message("l1", "Hey Alex", "u3"), BubbleGroupPosition.Solo, isOwn = false)
                        BubbleRow(message("l2", "I'm good", "u1"), BubbleGroupPosition(true, false), isOwn = true)
                        BubbleRow(message("l3", "How are you?", "u1"), BubbleGroupPosition(false, true), isOwn = true)
                    }
                }
            }
        }
        compose.waitForIdle()
        capture("04-light-conversation.png")
    }

    private fun presentation(
        message: Message,
        type: MessageType,
        attachment: AttachmentPresentation? = null,
        file: FilePresentation? = null,
    ) = MessagePresentation(
        id = message.id,
        chatId = message.chatId,
        senderId = message.senderId,
        type = type,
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

    private fun capture(name: String) {
        outputDir.mkdirs()
        var bitmap: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val composeView = root.getChildAt(0) as ComposeView
            val target = Bitmap.createBitmap(
                composeView.width.coerceAtLeast(1),
                composeView.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            composeView.draw(Canvas(target))
            bitmap = target
        }
        FileOutputStream(File(outputDir, name)).use { stream ->
            requireNotNull(bitmap) { "ComposeView 没有画出来" }.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
    }
}
