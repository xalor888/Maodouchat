package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailComposerInput
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatlist.BottomNavBar
import com.maodouchat.ui.screen.chatlist.ChatListItem
import com.maodouchat.ui.theme.MotionSettings
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「Telegram 水平」回归基线（GPU 无关，Robolectric mdpi 320×470dp）。
 *
 * 与 [RecompositionBaselineTest] 的区别：那边固定「跳 10 行」的硬上限；这里按任务书
 * 第 7 轮口径**逐行滚动 20 行**、切换 4 个 tab、并输出 TSV 供脚本汇总。数字同样取
 * `onScopeEnter`，只允许变小（上限 = 本次实测值）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RenderBaselineReportTest {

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
    fun chatListScrollTwentyRows() {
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

        val reading = measure {
            repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        }
        println("BASELINE chatlist scroll 20 rows: ${reading.describe()}")
        RenderReport.record("chatlist_scroll_20_rows", reading.enters, "scope_enters", "jvm-robolectric")
        assertTrue(
            "会话列表逐行滚动 20 行的 scope 进入数（${reading.enters}）超出上线 $CHAT_LIST_SCROLL_20_CAP",
            reading.enters <= CHAT_LIST_SCROLL_20_CAP,
        )
    }

    @Test
    fun chatDetailScrollTwentyRows() {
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

        val reading = measure {
            repeat(20) { step -> runBlocking { listState.scrollToItem(step + 1) } }
        }
        println("BASELINE chatdetail scroll 20 rows: ${reading.describe()}")
        RenderReport.record("chatdetail_scroll_20_rows", reading.enters, "scope_enters", "jvm-robolectric")
        assertTrue(
            "聊天详情逐行滚动 20 行的 scope 进入数（${reading.enters}）超出上限 $CHAT_DETAIL_SCROLL_20_CAP",
            reading.enters <= CHAT_DETAIL_SCROLL_20_CAP,
        )
    }

    @Test
    fun composerPerCharacterCost() {
        var text by mutableStateOf("")
        compose.setContent {
            MaterialTheme {
                ChatDetailComposerInput(
                    value = text,
                    onValueChange = { text = it },
                    isSending = false,
                    onSend = {},
                )
            }
        }
        compose.waitForIdle()

        val reading = measure {
            listOf("h", "he", "hel", "hell", "hello").forEach { next ->
                text = next
                compose.waitForIdle()
            }
        }
        val perChar = reading.enters / 5.0
        println("BASELINE composer 5 chars: ${reading.describe()} perChar=$perChar")
        RenderReport.record("composer_per_char", "%.1f".format(perChar), "scope_enters", "jvm-robolectric")
        RenderReport.record("composer_compositions_5chars", reading.compositions, "compositions", "jvm-robolectric")
        assertTrue(
            "输入每字符重组 ${perChar} 次，超出上限 $TYPING_PER_CHAR_CAP",
            perChar <= TYPING_PER_CHAR_CAP,
        )
    }

    /**
     * 对照：裸 [BasicTextField] 的每字符成本（本仓输入框的「地板」）。
     * 用来判断 [composerPerCharacterCost] 里有多少是我们自己的外壳。
     */
    @Test
    fun composerTextFieldFloor() {
        var value by mutableStateOf(TextFieldValue("", TextRange(0)))
        compose.setContent {
            MaterialTheme {
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    cursorBrush = SolidColor(androidx.compose.ui.graphics.Color.Black),
                )
            }
        }
        compose.waitForIdle()

        val reading = measure {
            listOf("h", "he", "hel", "hell", "hello").forEach { next ->
                value = TextFieldValue(next, TextRange(next.length))
                compose.waitForIdle()
            }
        }
        println("BASELINE bare BasicTextField 5 chars: ${reading.describe()}")
        RenderReport.record("composer_bare_textfield", reading.enters, "scope_enters", "jvm-robolectric", "floor for 5 chars")
    }

    /**
     * 底部 tab 切换：真实 [BottomNavBar] + 每页一份 20 行会话列表。
     * 页面用 `key(tab)` 整页替换，等价于 pager 切换到未组合页的最坏情况。
     */
    @Test
    fun bottomTabSwitchCost() {
        var tab by mutableIntStateOf(0)
        val data = chats(20)
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                        key(tab) {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(data, key = { it.id }) { chat ->
                                    ChatListItem(chat = chat, onClick = {})
                                }
                            }
                        }
                    }
                    BottomNavBar(selectedTab = tab, onTabSelected = { tab = it })
                }
            }
        }
        compose.waitForIdle()

        val readings = mutableListOf<Int>()
        repeat(3) { index ->
            val reading = measure {
                tab = index + 1
                compose.waitForIdle()
            }
            println("BASELINE tab switch ${index}->${index + 1}: ${reading.describe()}")
            readings += reading.enters
        }
        val median = readings.sorted()[1]
        RenderReport.record("tab_switch", median, "scope_enters", "jvm-robolectric", "median of 3 switches")
        assertTrue("切换 tab 的 scope 进入中位数（$median）超出上限 $TAB_SWITCH_CAP", median <= TAB_SWITCH_CAP)
    }

    /** 对照：只切底栏、内容页为空。用来把 262 拆成「底栏动画」与「新页组合」两部分。 */
    @Test
    fun bottomTabSwitchNavOnlyCost() {
        var tab by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().weight(1f))
                    BottomNavBar(selectedTab = tab, onTabSelected = { tab = it })
                }
            }
        }
        compose.waitForIdle()

        val reading = measure {
            tab = 1
            compose.waitForIdle()
        }
        println("BASELINE tab switch nav-only 0->1: ${reading.describe()}")
        RenderReport.record("tab_switch_nav_only", reading.enters, "scope_enters", "jvm-robolectric")
        assertTrue(
            "只切底栏的 scope 进入（${reading.enters}）超出上限 $TAB_SWITCH_NAV_ONLY_CAP",
            reading.enters <= TAB_SWITCH_NAV_ONLY_CAP,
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

    companion object {
        /** 会话列表逐行滚动 20 行的实测 scope 进入上限（2026-12-07 首次量定）。 */
        // 2026-12-14：会话列表新增置顶/日期吸顶玻璃标题（5 组 × GlassSurface），
        // 逐行滚动 20 行 +8 scope；按实测收紧到 532，不再留余量。
        const val CHAT_LIST_SCROLL_20_CAP = 532

        /**
         * 聊天详情逐行滚动 20 行的实测 scope 进入上限。
         *
         * 2026-12-07 首次量定 650，第 10 轮条件调用后 600，第 11 轮拆掉行内
         * `AnimatedVisibility`（每行 9 个内部 scope）后 500，无 URL 正文不再组合
         * `LinkPreviewSlot` 后 480。
         */
        const val CHAT_DETAIL_SCROLL_20_CAP = 480

        /** 输入每字符的实测重组上限（含 BasicTextField 内部 scope）。 */
        const val TYPING_PER_CHAR_CAP = 14.2

        /** 切 tab 的实测重组上限（底栏 + 整页 20 行）。 */
        // 2026-12-14：会话列表吸顶分组标题带来 +29 scope；按实测 186 纳管。
        const val TAB_SWITCH_CAP = 186

        /** 只切底栏（内容页为空）的实测上限：颜色动画下沉后 126 → 21。 */
        const val TAB_SWITCH_NAV_ONLY_CAP = 21

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
