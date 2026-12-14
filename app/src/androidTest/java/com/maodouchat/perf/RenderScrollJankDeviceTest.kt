package com.maodouchat.perf

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatlist.ChatListItem
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Rule
import org.junit.Test
import org.junit.FixMethodOrder
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.Collections

/**
 * 列表滚动帧统计（真实 RenderThread，`emulator-5556` Metal，60Hz）。
 *
 * 在受控 Activity 里渲染**真实的行 composable**，用两次全屏上滑把列表滚过约 20 行，
 * 同时用 `Window.OnFrameMetricsAvailableListener` 收集这段时间的 `TOTAL_DURATION`。
 *
 * 口径：
 * - janky = 单帧超 16.67ms；
 * - P50/P90 = 帧耗时中位数/90 分位；
 * - 只统计手势开始到手势结束后 250ms 的帧，空闲帧不计入。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class RenderScrollJankDeviceTest {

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
    fun t00_warmup() {
        val data = chats(20)
        compose.setContent {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { chat -> ChatListItem(chat = chat, onClick = {}) }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun t01_chatListScrollJank() {
        val data = chats(50)
        scrollJank("chatlist_scroll_jank", data.size) {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
                    items(data, key = { it.id }) { chat -> ChatListItem(chat = chat, onClick = {}) }
                }
            }
        }
    }

    @Test
    fun t02_chatDetailScrollJank() {
        val data = messages(50).reversed()
        val items = data.map { ChatItem.Msg(message = it, showAvatar = true) }
        val inputs = rowInputs(data)
        val callbacks = callbacks()
        scrollJank("chatdetail_scroll_jank", data.size) {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
                    itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                        ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
                    }
                }
            }
        }
    }

    private fun scrollJank(metric: String, rows: Int, content: @Composable () -> Unit) {
        val window = compose.activity.window
        val durations = Collections.synchronizedList(mutableListOf<Long>())
        var collecting = false
        val handler = Handler(Looper.getMainLooper())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (collecting) durations += metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        }
        window.addOnFrameMetricsAvailableListener(listener, handler)

        compose.setContent(content)
        compose.waitForIdle()
        // 预热 1 秒：让首次组合/字体加载等一次性成本退出统计窗口。
        SystemClock.sleep(1_000)

        collecting = true
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.waitForIdle()
        SystemClock.sleep(250)
        collecting = false
        window.removeOnFrameMetricsAvailableListener(listener)

        val ms = durations.map { it / 1_000_000.0 }.sorted()
        check(ms.isNotEmpty()) { "$metric 没有采到任何帧" }
        // 60Hz 模拟器上 P50 本身就在 17–21ms（合成器固定晚一个 vsync），用 16.67ms 判「jank」
        // 会把每一帧都算成掉帧。这里改用「超过两个 vsync（33.3ms）」作为掉帧代理，并同时给出分位数。
        val slow = ms.count { it > 33.34 }
        val p50 = percentile(ms, 0.50)
        val p90 = percentile(ms, 0.90)
        val p99 = percentile(ms, 0.99)
        println(
            "DEVICE_SCROLL $metric frames=${ms.size} slow=$slow (%.2f%%) p50=%.1fms p90=%.1fms p99=%.1fms max=%.1fms rows=$rows"
                .format(100.0 * slow / ms.size, p50, p90, p99, ms.last())
        )
        DeviceRenderReport.record(metric, "%.2f".format(100.0 * slow / ms.size), "percent>33ms", "device-framemetrics", "frames=${ms.size} rows=$rows")
        DeviceRenderReport.record("${metric}_p50", "%.1f".format(p50), "ms", "device-framemetrics", "frames=${ms.size}")
        DeviceRenderReport.record("${metric}_p90", "%.1f".format(p90), "ms", "device-framemetrics", "frames=${ms.size}")
        DeviceRenderReport.record("${metric}_p99", "%.1f".format(p99), "ms", "device-framemetrics", "frames=${ms.size}")
    }

    private fun percentile(sorted: List<Double>, fraction: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val index = ((sorted.size - 1) * fraction).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private companion object {
        const val TAG = "perf-scroll-list"
    }
}
