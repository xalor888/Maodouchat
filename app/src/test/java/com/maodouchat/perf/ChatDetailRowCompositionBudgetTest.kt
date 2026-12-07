package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.component.MessageBubble
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatdetail.ChatMessageRow
import com.maodouchat.ui.theme.MotionSettings
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「单行组合预算」：聊天详情一行在不同层次上的**冷组合** scope 数。
 *
 * 口径与 [RenderBaselineReportTest] 一致：`RecompositionCounter` 的 `scopeEnters`。
 * 用 `key(n)` 强制整棵子树全新组合，数一次全新组合要进入多少个 `RecomposeScope`：
 *
 * | 层 | scope |
 * |---|---|
 * | 裸 Text | 4 |
 * | MessageBubble | 15 |
 * | ChatMessageRow | 16 |
 * | ChatDetailTimelineItem（含 LazyColumn 容器） | 34 |
 *
 * 第 11 轮把行内 `AnimatedVisibility`（6 个内部 scope + 3 个 `Transition.animateTo`）
 * 换成两条 `Animatable`（值只在绘制/测量阶段读）后：46 → 34（行本体）、55 → 34（整行）。
 *
 * 只允许往下走。加一层包装/加一个动画都要在这里显式买单。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailRowCompositionBudgetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val messages = List(50) { index ->
        Message(
            id = "msg-$index",
            chatId = "chat-0",
            senderId = if (index % 2 == 0) "u1" else "u2",
            content = "第 $index 条消息，长度用来撑开气泡，模拟真实会话内容。",
            timestamp = 1_700_000_000_000L + index * 60_000L,
        )
    }

    private fun rowState(message: Message, index: Int) = ChatMessageRowState(
        message = message,
        isOwn = message.senderId == "u1",
        showAvatar = true,
        showSenderName = true,
        isGroupEdge = false,
        senderName = "用户",
        replyToPreview = null,
        isSearchHit = false,
        animateEntry = index == 0,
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
        isGroupChat = true,
    )

    private val callbacks = ChatDetailTimelineCallbacks(
        jumpToMessage = {},
        onBubblePlaced = { _, _ -> },
        onBubbleRemoved = {},
        onShowFullscreenImage = {},
        onShowFullscreenVideo = {},
        onCopyTranscript = {},
        onReplyWithMention = {},
        onDismissSafetyForMessage = {},
        onToggleSelection = {},
        onRetryMessage = {},
        onMessageActions = {},
        onOpenProfile = {},
        onShowReadReceipts = {},
        onRequestOpenFile = {},
        onPauseFileTransfer = {},
        onResumeFileTransfer = {},
        onCancelFileTransfer = {},
        onRequestMediaAttachment = {},
        onRequestVoiceTranscript = {},
        onSetMessageReaction = { _, _ -> },
        onVotePoll = { _, _ -> },
        onRevealSpoilerMedia = {},
        onMarkViewOnceOpened = {},
        onSendBotCallback = { _, _, _ -> },
        onLoadReadReceipts = {},
        resolveSenderName = { _, _ -> null },
    )

    private val inputs = ChatDetailTimelineRowInputs(
        currentUserId = "u1",
        chatId = "chat-0",
        chatIsGroup = true,
        isGroupChat = true,
        messages = messages,
        messagesById = messages.associateBy { it.id },
        motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
    )

    private fun freshCompositionScopes(name: String, content: @Composable () -> Unit): Int {
        var n by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(n) { content() }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        n += 1
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        RenderReport.record(name, enters, "scope_enters", "jvm-robolectric", "cold composition of one row layer")
        return enters
    }

    private val message = Message(
        id = "msg-row",
        chatId = "chat-0",
        senderId = "u2",
        content = "第 1 条消息，长度用来撑开气泡，模拟真实会话内容。",
        timestamp = 1_700_000_060_000L,
    )

    @Test
    fun bareTextRow() {
        val enters = freshCompositionScopes("row_layer_bare_text") { Text("row hello") }
        assertTrue("裸 Text 行冷组合 $enters 超出上限 $BARE_TEXT_CAP", enters <= BARE_TEXT_CAP)
    }

    @Test
    fun messageBubbleRow() {
        val enters = freshCompositionScopes("row_layer_bubble") {
            MessageBubble(
                message = message,
                isOwnMessage = false,
                showAvatar = true,
                showSenderName = true,
                isGroupEdge = false,
                senderName = "用户",
                isGroupChat = true,
            )
        }
        assertTrue("MessageBubble 冷组合 $enters 超出上限 $BUBBLE_CAP", enters <= BUBBLE_CAP)
    }

    @Test
    fun chatMessageRowRow() {
        val enters = freshCompositionScopes("row_layer_message_row") {
            ChatMessageRow(
                state = rowState(message, 1),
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
        assertTrue("ChatMessageRow 冷组合 $enters 超出上限 $MESSAGE_ROW_CAP", enters <= MESSAGE_ROW_CAP)
    }

    @Test
    fun timelineItemRow() {
        val items = messages.reversed().map { ChatItem.Msg(message = it, showAvatar = true) }
        val enters = freshCompositionScopes("row_layer_timeline_item") {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(items.take(1), key = { _, item -> item.listKey }) { index, item ->
                    ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
                }
            }
        }
        assertTrue("ChatDetailTimelineItem 冷组合 $enters 超出上限 $TIMELINE_ITEM_CAP", enters <= TIMELINE_ITEM_CAP)
    }

    companion object {
        const val BARE_TEXT_CAP = 4
        const val BUBBLE_CAP = 15
        const val MESSAGE_ROW_CAP = 16
        const val TIMELINE_ITEM_CAP = 34

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
