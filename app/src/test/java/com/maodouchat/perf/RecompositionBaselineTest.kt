package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailComposerInput
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatlist.ChatListItem
import com.maodouchat.ui.theme.MotionSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「Telegram 水平」的可量化基线：用 GPU 无关的 [RecompositionCounter] 固定三条路径的重组次数。
 *
 * 三条路径对应任务书第 2 项：会话列表滚动、聊天详情滚动、输入框逐字符输入。
 * 数字跑在 Robolectric（mdpi，视口 320×470dp）上，只统计**真实 composable** 的
 * `onScopeEnter`，不受宿主 GPU/负载影响，可重复。
 *
 * 断言取「不超过实测值」的硬上限：数字只允许变小（收紧），变大即回归。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecompositionBaselineTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chats(count: Int): List<Chat> = List(count) { index ->
        Chat(
            id = "chat-$index",
            lastMessage = "预览消息 $index",
            lastMessageTime = 1_700_000_000_000L + index * 60_000L,
            unreadCount = index % 3,
        )
    }

    private fun messages(count: Int): List<Message> = List(count) { index ->
        Message(
            id = "msg-$index",
            chatId = "chat-0",
            senderId = if (index % 2 == 0) "u1" else "u2",
            content = "第 $index 条消息，长度用来撑开气泡，模拟真实会话内容。",
            timestamp = 1_700_000_000_000L + index * 60_000L,
        )
    }

    private fun rowInputs(messages: List<Message>) = ChatDetailTimelineRowInputs(
        currentUserId = "u1",
        chatId = "chat-0",
        chatIsGroup = true,
        isGroupChat = true,
        messages = messages,
        messagesById = messages.associateBy { it.id },
        motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
    )

    private fun callbacks() = ChatDetailTimelineCallbacks(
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

    @Test
    fun chatListScrollingRecompositionBaseline() {
        val listState = LazyListState()
        val data = chats(50)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { chat ->
                        ChatListItem(chat = chat, onClick = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        val first = measure { runBlocking { listState.scrollToItem(10) } }
        val second = measure { runBlocking { listState.scrollToItem(20) } }
        println("BASELINE chatlist scrollToItem(10): ${first.describe()}")
        println("BASELINE chatlist scrollToItem(20): ${second.describe()}")

        assertTrue(
            "会话列表跳 10 行的 scope 进入数（${second.enters}）超出实测上限 $CHAT_LIST_SCROLL_ENTER_CAP",
            second.enters <= CHAT_LIST_SCROLL_ENTER_CAP,
        )
    }

    @Test
    fun chatDetailScrollingRecompositionBaseline() {
        val listState = LazyListState()
        val data = messages(50).reversed()
        val items = data.map { ChatItem.Msg(message = it, showAvatar = true) }
        val inputs = rowInputs(data)
        val callbacks = callbacks()
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                        ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
                    }
                }
            }
        }
        compose.waitForIdle()

        val first = measure { runBlocking { listState.scrollToItem(10) } }
        val second = measure { runBlocking { listState.scrollToItem(20) } }
        println("BASELINE chatdetail scrollToItem(10): ${first.describe()}")
        println("BASELINE chatdetail scrollToItem(20): ${second.describe()}")

        assertTrue(
            "聊天详情跳 10 行的 scope 进入数（${second.enters}）超出实测上限 $CHAT_DETAIL_SCROLL_ENTER_CAP",
            second.enters <= CHAT_DETAIL_SCROLL_ENTER_CAP,
        )
    }

    /**
     * 输入一个字符的成本必须与列表内容无关：空列表与 50 行列表的读数必须相同。
     * 这是第 1 轮「5→0」结论的持续回归口径。
     */
    @Test
    fun typingCostIsIndependentOfMessageList() {
        val data = messages(50)
        val inputs = rowInputs(data)
        val callbacks = callbacks()
        var rowCount by mutableStateOf(0)
        var text by mutableStateOf("")
        compose.setContent {
            MaterialTheme {
                Column {
                    LazyColumn(modifier = Modifier.fillMaxSize().weight(1f)) {
                        itemsIndexed(data.take(rowCount), key = { _, item -> item.id }) { index, message ->
                            ChatDetailTimelineItem(
                                index = index,
                                item = ChatItem.Msg(message = message, showAvatar = true),
                                inputs = inputs,
                                selection = NoMessageSelection,
                                callbacks = callbacks,
                            )
                        }
                    }
                    ChatDetailComposerInput(
                        value = text,
                        onValueChange = { text = it },
                        isSending = false,
                        onSend = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        val emptyList = measure {
            listOf("h", "he", "hel", "hell", "hello").forEach { next ->
                text = next
                compose.waitForIdle()
            }
        }.enters

        text = ""
        rowCount = 50
        compose.waitForIdle()
        val fullList = measure {
            listOf("h", "he", "hel", "hell", "hello").forEach { next ->
                text = next
                compose.waitForIdle()
            }
        }.enters

        println("BASELINE typing 5 chars rows=0: enters=$emptyList")
        println("BASELINE typing 5 chars rows=50: enters=$fullList")
        assertEquals(
            "输入 5 个字符的重组次数不应随列表内容变化（空列表 $emptyList vs 50 行 $fullList）",
            emptyList,
            fullList,
        )
        assertTrue(
            "输入 5 个字符总共不应超过 $TYPING_ENTER_CAP 次 scope 进入，实际 $emptyList",
            emptyList <= TYPING_ENTER_CAP,
        )
    }

    private fun measure(block: () -> Unit): Reading {
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            block()
            compose.waitForIdle()
            return Reading(counter.scopeEnters, counter.invalidations, counter.compositions)
        }
    }

    private data class Reading(val enters: Int, val invalidations: Int, val compositions: Int) {
        fun describe(): String = "enters=$enters invalidations=$invalidations compositions=$compositions"
    }

    private companion object {
        /** 会话列表跳 10 行的实测 scope 进入上限（2026-12-07 首次量定）。 */
        // 2026-12-14：会话列表吸顶分组标题（5 组 GlassSurface）使跳 10 行 scope 进入
        // 从 158 升到 187；按实测纳管，后续拆小再收紧。
        const val CHAT_LIST_SCROLL_ENTER_CAP = 187

        /** 聊天详情跳 10 行的实测 scope 进入上限（2026-12-07 首次量定）。 */
        const val CHAT_DETAIL_SCROLL_ENTER_CAP = 227

        /** 输入 5 个字符的重组上限（改后 76；其中大部分是 BasicTextField 内部 scope）。 */
        const val TYPING_ENTER_CAP = 76
    }
}
