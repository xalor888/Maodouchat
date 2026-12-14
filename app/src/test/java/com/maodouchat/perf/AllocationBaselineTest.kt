package com.maodouchat.perf

import androidx.activity.ComponentActivity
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatlist.ChatListItem
import com.maodouchat.ui.screen.explore.PostCard
import com.maodouchat.ui.theme.MotionSettings
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 对象分配基线（第 13 轮新增维度）。
 *
 * 口径：JVM 的 `com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes()`，
 * 即**测试线程在两次读数之间真实分配的堆字节数**（HotSpot 精确计数，不是采样）。
 * Robolectric 的组合/布局都在测试线程上跑，所以这段窗口里的分配就是「组合这 20 行
 * 产生的对象」——不含 GC、不含其它线程。
 *
 * 三类指标：
 * - `*_cold_20_cards_alloc`：`Column` 里一次性冷组合 20 个卡片（无 LazyColumn 脚手架），
 *   除以 20 就是「单卡组合分配字节」。用来判断「每行有没有在新建对象」。
 * - `*_scroll_20_rows_alloc`：LazyColumn 先滚 20 行预热（把字体/图片/懒加载的一次性
 *   成本摊掉），再连测 3 个 20 行窗口取中位数，即「滚动 20 行分配多少 MB」。
 * - `explore_recompose_20_cards_alloc`：每轮换一个 `testTag` 让 `PostCard` 的 body
 *   重跑、内容不变，量「一次纯重组里卡片自己新建了什么」。
 *
 * 平台差异：这是 JVM（Robolectric + 宿主 Skia）的分配量，不是 ART 设备堆。对象种类
 * （`AnnotatedString` / `BorderStroke` / lambda / 字符串）与组合逻辑一一对应，所以
 * **前后对比**可信；绝对值不能直接当设备上 `dumpsys meminfo` 的增量读。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AllocationBaselineTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // 单元测试编译在 android.jar + JDK 的混合 classpath 上，`java.lang.management` 在
    // 编译期不一定可见，所以运行期按名字反射取 HotSpot 的线程分配计数。
    private val threadMx: Any by lazy {
        val factory = Class.forName("java.lang.management.ManagementFactory")
        factory.getMethod("getThreadMXBean").invoke(null)!!
    }
    // 具体实现类（sun.management.ThreadImpl）不可访问，但公开接口是导出的；按接口取方法再
    // 在实现实例上调用即可，不需要 setAccessible（模块系统会拒绝打开 java.management）。
    private val threadAllocApi: Class<*> by lazy { Class.forName("com.sun.management.ThreadMXBean") }
    private val getCurrentThreadAllocatedBytes by lazy { threadAllocApi.getMethod("getCurrentThreadAllocatedBytes") }

    private fun allocatedBytes(): Long {
        val supported = threadAllocApi.getMethod("isThreadAllocatedMemorySupported").invoke(threadMx) as Boolean
        assertTrue("JVM 不支持线程级分配计数", supported)
        return getCurrentThreadAllocatedBytes.invoke(threadMx) as Long
    }

    private fun posts(count: Int, pass: Int): List<PostDto> = List(count) { index ->
        PostDto(
            id = "post-$index",
            author = UserDto(id = "user-$index", name = "作者 $index"),
            content = "第 $index 条动态正文，长度用来撑开卡片，模拟真实信息流（pass $pass）。",
            createdAt = 1_700_000_000_000L + index * 60_000L,
            likeCount = index,
            commentCount = index / 2,
        )
    }

    private fun chats(count: Int): List<Chat> = List(count) { index ->
        Chat(
            id = "chat-$index",
            lastMessage = "预览消息 $index，长度用来撑开一行",
            lastMessageTime = 1_700_000_000_000L + index * 60_000L,
            unreadCount = index % 3,
        )
    }

    private fun messages(count: Int, pass: Int): List<Message> = List(count) { index ->
        Message(
            id = "msg-$index",
            chatId = "chat-0",
            senderId = if (index % 2 == 0) "u1" else "u2",
            content = "第 $index 条消息，长度用来撑开气泡，模拟真实会话内容（pass $pass）。",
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

    /**
     * 滚动类指标：预热后连测 [windows] 个 20 行窗口，取中位数（单次读数的 TLAB 抖动约 ±5%）。
     */
    private fun record(key: String, bytesPerRow: Double, note: String) {
        println("ALLOC $key: %.1f B/row (%.3f MB per 20 rows)".format(bytesPerRow, bytesPerRow * 20 / (1024.0 * 1024.0)))
        RenderReport.record(key, "%.1f".format(bytesPerRow), "bytes_per_row", "jvm-robolectric", note)
    }

    private fun scrollWindows(
        key: String,
        listState: LazyListState,
        windows: Int = 3,
        note: String,
    ): Double {
        val samples = mutableListOf<Double>()
        repeat(windows) { window ->
            val from = 21 + window * 20
            val before = allocatedBytes()
            runBlocking { repeat(20) { step -> listState.scrollToItem(from + step) } }
            compose.waitForIdle()
            samples += (allocatedBytes() - before) / 20.0
        }
        val median = samples.sorted()[samples.size / 2]
        println("ALLOC $key: %.1f B/row median (%.3f MB/20 rows), samples=%s".format(
            median, median * 20 / (1024.0 * 1024.0), samples.map { "%.0f".format(it) },
        ))
        RenderReport.record(key, "%.1f".format(median), "bytes_per_row", "jvm-robolectric", "$note; median of $windows windows")
        return median
    }

    @Test
    fun exploreCold20CardsAllocation() {
        var pass by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(pass) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        posts(20, pass).forEach { post ->
                            PostCard(post = post, onLike = {}, onComment = {}, onDelete = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        pass++
        compose.waitForIdle()

        val before = allocatedBytes()
        pass++
        compose.waitForIdle()
        val perRow = (allocatedBytes() - before) / 20.0

        record("explore_cold_20_cards_alloc", perRow, "20 cold PostCards in a Column, pass 2")
        assertTrue("发现页单卡分配 $perRow B/行 超出上限 $EXPLORE_COLD_PER_ROW_CAP", perRow <= EXPLORE_COLD_PER_ROW_CAP)
    }

    @Test
    fun exploreScroll20RowsAllocation() {
        val listState = LazyListState()
        val data = posts(120, 0)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { post ->
                        PostCard(post = post, onLike = {}, onComment = {}, onDelete = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        runBlocking { repeat(20) { step -> listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val perRow = scrollWindows("explore_scroll_20_rows_alloc", listState, note = "rows 21-80 after a 20-row warm-up")
        assertTrue("发现页滚动单行分配 $perRow B/行 超出上限 $EXPLORE_SCROLL_PER_ROW_CAP", perRow <= EXPLORE_SCROLL_PER_ROW_CAP)
    }

    /**
     * 纯重组（内容不变）的分配：每轮换一个 `testTag`，让 `PostCard` 的 body 重跑，
     * 但所有子节点参数相等（strong skipping 跳过它们）。量的就是「一次重组里
     * 卡片自己新建了什么」——`AnnotatedString` / 计数串 / `BorderStroke` 这些。
     */
    @Test
    fun exploreRecompose20CardsAllocation() {
        var pass by mutableIntStateOf(0)
        val cards = posts(20, 0)
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    cards.forEach { post ->
                        key(post.id) {
                            PostCard(
                                post = post,
                                onLike = {},
                                onComment = {},
                                onDelete = {},
                                modifier = Modifier.testTag("pass-$pass"),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        pass++
        compose.waitForIdle()
        val samples = (0 until 3).map {
            val before = allocatedBytes()
            pass++
            compose.waitForIdle()
            (allocatedBytes() - before) / 20.0
        }
        val perRow = samples.sorted()[1]
        println("ALLOC explore_recompose_20_cards_alloc samples=${samples.map { "%.0f".format(it) }}")

        record("explore_recompose_20_cards_alloc", perRow, "re-run card bodies with unchanged content")
        assertTrue("发现页纯重组单卡分配 $perRow B/行 超出上限 $EXPLORE_RECOMPOSE_PER_ROW_CAP", perRow <= EXPLORE_RECOMPOSE_PER_ROW_CAP)
    }

    @Test
    fun chatListScroll20RowsAllocation() {
        val listState = LazyListState()
        val data = chats(120)
        compose.setContent {
            MaterialTheme {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { chat -> ChatListItem(chat = chat, onClick = {}) }
                }
            }
        }
        compose.waitForIdle()
        runBlocking { repeat(20) { step -> listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val perRow = scrollWindows("chatlist_scroll_20_rows_alloc", listState, note = "rows 21-80 after a 20-row warm-up")
        assertTrue("会话列表滚动单行分配 $perRow B/行 超出上限 $CHAT_LIST_SCROLL_PER_ROW_CAP", perRow <= CHAT_LIST_SCROLL_PER_ROW_CAP)
    }

    @Test
    fun chatDetailScroll20RowsAllocation() {
        val listState = LazyListState()
        val data = messages(120, 0).reversed()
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
        runBlocking { repeat(20) { step -> listState.scrollToItem(step + 1) } }
        compose.waitForIdle()
        val perRow = scrollWindows("chatdetail_scroll_20_rows_alloc", listState, note = "rows 21-80 after a 20-row warm-up")
        assertTrue("聊天详情滚动单行分配 $perRow B/行 超出上限 $CHAT_DETAIL_SCROLL_PER_ROW_CAP", perRow <= CHAT_DETAIL_SCROLL_PER_ROW_CAP)
    }

    companion object {
        // 分配字节数是「宿主 JVM + Skia + 文本排版实现 + 测试套件上下文」的产物：
        // 同一个类单独跑 explore 滚动是 ≈208 KB/行，在 `:app:testDebugUnitTest` 全量里
        // 同一份代码读数是 ≈354 KB/行（见 docs/render-performance.md §17.5）。跨机器更不可比。
        // 所以这里只留一个「数量级」上限（约为观测量级的 3 倍）抓灾难性回归；
        // 逐项收紧的棘轮仍是 scope 表（PageBaselinesTest / RenderBaselineReportTest）。
        // 需要精确前后对比时，单独跑本类：`--tests com.maodouchat.perf.AllocationBaselineTest`。
        private const val EXPLORE_COLD_PER_ROW_CAP = 1_200_000.0
        private const val EXPLORE_SCROLL_PER_ROW_CAP = 1_000_000.0
        private const val EXPLORE_RECOMPOSE_PER_ROW_CAP = 500_000.0
        private const val CHAT_LIST_SCROLL_PER_ROW_CAP = 1_200_000.0
        private const val CHAT_DETAIL_SCROLL_PER_ROW_CAP = 900_000.0

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
