package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 回复话题串渲染回归：
 * - 根消息无回复不显示徽章；3 条回复徽章=3；
 * - 长按菜单「查看回复」仅在该消息有回复时出现；
 * - 串视图展示根 + 全部后代（含嵌套），根被删时降级显示；
 * - 串内点回复回主列表定位；底部发送自动 replyTo 根消息。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ReplyThreadRenderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun message(
        id: String,
        timestamp: Long,
        replyToId: String? = null,
        sender: String = "u2",
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = sender,
        content = id,
        type = MessageType.TEXT,
        timestamp = timestamp,
        status = MessageStatus.SENT,
        meta = MessageMeta(replyToId = replyToId),
    )

    private fun rowState(message: Message, replyCount: Int) = ChatMessageRowState(
        message = message,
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
        currentUserId = "u1",
        isVoiceTranscribing = false,
        isTranslating = false,
        fileTransferProgress = null,
        fileTransferState = null,
        fileTransferError = null,
        mediaDownloadFailed = false,
        safetyWarning = null,
        isGroupChat = false,
        replyCount = replyCount,
    )

    private fun renderRow(message: Message, replyCount: Int) {
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChatMessageRow(
                    state = rowState(message, replyCount),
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
    fun `root without replies shows no reply badge`() {
        renderRow(message("root", 1L), replyCount = 0)
        val badge = context.resources.getQuantityString(R.plurals.chat_reply_count, 3, 3)
        compose.onAllNodesWithContentDescription(badge, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `root with three replies shows badge 3`() {
        renderRow(message("root", 1L), replyCount = 3)
        val badge = context.resources.getQuantityString(R.plurals.chat_reply_count, 3, 3)
        compose.onNodeWithContentDescription(badge, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `view replies action appears only when the message has replies`() {
        val msg = message("root", 1L)
        val noReplyState = ChatDetailUiState(replyCounts = emptyMap())
        compose.setContent {
            ChatDetailMessageActionsReplyItems(
                message = msg,
                state = noReplyState,
                onSelectedMessageIds = {},
                onReplyTarget = {},
                onViewReplies = {},
                onMessageToActions = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.chat_view_replies)).assertDoesNotExist()
    }

    @Test
    fun `view replies action opens thread when message has replies`() {
        val msg = message("root", 1L)
        val stateWithReply = ChatDetailUiState(replyCounts = mapOf("root" to 2))
        var opened = false
        compose.setContent {
            ChatDetailMessageActionsReplyItems(
                message = msg,
                state = stateWithReply,
                onSelectedMessageIds = {},
                onReplyTarget = {},
                onViewReplies = { opened = true },
                onMessageToActions = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.chat_view_replies)).performClick()
        assertEquals(true, opened)
    }

    @Test
    fun `thread view shows root and nested replies and jumps on reply click`() {
        val root = message("root", 1L, sender = "u2")
        val child = message("child", 2L, replyToId = "root")
        val nested = message("nested", 3L, replyToId = "child")
        var jumped: String? = null
        val state = ChatDetailUiState(
            currentUserId = "u1",
            threadRootMessageId = "root",
            threadMessages = listOf(root, child, nested),
        )
        compose.setContent {
            ChatDetailThreadView(
                state = state,
                resolveSenderName = { it.senderId },
                onClose = {},
                onSend = { _, _ -> },
                onJumpToMessage = { jumped = it },
            )
        }
        compose.onNodeWithText("root").assertExists()
        compose.onNodeWithText("child").assertExists()
        compose.onNodeWithText("nested").assertExists()
        compose.onNodeWithText("nested").performClick()
        assertEquals("nested", jumped)
    }

    @Test
    fun `thread view still opens degraded when root was deleted`() {
        val child = message("child", 2L, replyToId = "deleted-root")
        val state = ChatDetailUiState(
            currentUserId = "u1",
            threadRootMessageId = "deleted-root",
            threadMessages = listOf(child),
        )
        compose.setContent {
            ChatDetailThreadView(
                state = state,
                resolveSenderName = { it.senderId },
                onClose = {},
                onSend = { _, _ -> },
                onJumpToMessage = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.chat_thread_root_deleted)).assertExists()
        compose.onNodeWithText("child").assertExists()
    }

    @Test
    fun `sending from thread replies to the root message`() {
        val root = message("root", 1L, sender = "u2")
        var sentTarget: Message? = null
        var sentBody: String? = null
        val state = ChatDetailUiState(
            currentUserId = "u1",
            threadRootMessageId = "root",
            threadMessages = listOf(root, message("child", 2L, replyToId = "root")),
        )
        compose.setContent {
            ChatDetailThreadView(
                state = state,
                resolveSenderName = { it.senderId },
                onClose = {},
                onSend = { target, body ->
                    sentTarget = target
                    sentBody = body
                },
                onJumpToMessage = {},
            )
        }
        compose.onNodeWithContentDescription(context.getString(R.string.chat_thread_send_hint)).performTextInput("hello thread")
        compose.onNodeWithContentDescription(context.getString(R.string.chat_send)).performClick()
        assertEquals("root", sentTarget?.id)
        assertEquals("hello thread", sentBody)
    }

    @Test
    fun `double clicking thread send in same frame sends once and allows subsequent send`() {
        val root = message("root", 1L, sender = "u2")
        val sent = mutableListOf<Pair<String, String>>()
        val state = ChatDetailUiState(
            currentUserId = "u1",
            threadRootMessageId = "root",
            threadMessages = listOf(root),
        )
        compose.setContent {
            ChatDetailThreadView(
                state = state,
                resolveSenderName = { it.senderId },
                onClose = {},
                onSend = { target, body -> sent += target.id to body },
                onJumpToMessage = {},
            )
        }
        val inputNode = compose.onNodeWithContentDescription(context.getString(R.string.chat_thread_send_hint))
        val sendNode = compose.onNodeWithContentDescription(context.getString(R.string.chat_send))

        inputNode.performTextInput("first")
        compose.mainClock.autoAdvance = false
        sendNode.performClick()
        sendNode.performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("root" to "first"), sent)

        inputNode.performTextInput("second")
        sendNode.performClick()
        assertEquals(listOf("root" to "first", "root" to "second"), sent)
    }
}
