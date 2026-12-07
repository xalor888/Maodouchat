package com.maodouchat.perf

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.component.MessageBubble
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.theme.MotionSettings
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.Collections

/**
 * 聊天详情「每行成本」分层归因：同一手势、同一数据，只换行内容。
 *
 * t01 纯 Text（地板）/ t02 只 MessageBubble / t03 完整 ChatDetailTimelineItem；
 * t06 把长帧按 FrameMetrics 阶段拆开（layout / draw / gpu / unknown-delay）。
 *
 * 2026-12-07 实测（emulator-5556 Metal，debug）：t01 p90 17–21ms、t02 p90 34–44ms、
 * t03 p90 67–85ms；t03 的长帧里 85–90% 是 UNKNOWN_DELAY（主线程未被调度），
 * layout/draw/input 全为 0——这台共享宿主上的 P90 混入了宿主争抢，只能同机同口径看趋势。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class RenderRowLayersDeviceTest {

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

    @Test
    fun t01_bareTextRows() = scrollJank("rowlayer_bare_text") {
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
            itemsIndexed(messages, key = { _, m -> m.id }) { index, message ->
                Text("row $index ${message.content}")
            }
        }
    }

    @Test
    fun t02_bubbleRows() = scrollJank("rowlayer_bubble") {
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
            itemsIndexed(messages, key = { _, m -> m.id }) { index, message ->
                MessageBubble(
                    message = message,
                    isOwnMessage = message.senderId == "u1",
                    showAvatar = true,
                    showSenderName = true,
                    isGroupEdge = false,
                    senderName = "用户",
                    isGroupChat = true,
                )
            }
        }
    }

    @Test
    fun t03_timelineRows() = scrollJank("rowlayer_timeline") {
        val data = messages.reversed()
        val items = data.map { ChatItem.Msg(message = it, showAvatar = true) }
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
            itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
            }
        }
    }

    /** 长帧阶段拆分：TL = TOTAL_DURATION，LAY = layout+measure，DRAW，SYNC，GPU。 */
    @Test
    fun t06_timelineStageBreakdown() {
        val data = messages.reversed()
        val items = data.map { ChatItem.Msg(message = it, showAvatar = true) }
        val window = compose.activity.window
        val rows = Collections.synchronizedList(mutableListOf<String>())
        var collecting = false
        val handler = Handler(Looper.getMainLooper())
        val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            if (!collecting) return@OnFrameMetricsAvailableListener
            val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
            rows += "tl=${total / 1_000_000} unk=${m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1_000_000} " +
                "input=${m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1_000_000} " +
                "anim=${m.getMetric(FrameMetrics.ANIMATION_DURATION) / 1_000_000} " +
                "lay=${m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000_000} " +
                "draw=${m.getMetric(FrameMetrics.DRAW_DURATION) / 1_000_000} " +
                "sync=${m.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000} " +
                "cmd=${m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1_000_000} " +
                "swap=${m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1_000_000} " +
                "gpu=${m.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000}"
        }
        window.addOnFrameMetricsAvailableListener(listener, handler)

        compose.setContent {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize().testTag(TAG)) {
                    itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                        ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
                    }
                }
            }
        }
        compose.waitForIdle()
        SystemClock.sleep(1_000)
        collecting = true
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.waitForIdle()
        SystemClock.sleep(250)
        collecting = false
        window.removeOnFrameMetricsAvailableListener(listener)
        rows.sortedByDescending { it.substringAfter("tl=").substringBefore(" ").toInt() }
            .take(6)
            .forEach { println("DEVICE_STAGE $it") }
    }

    private fun scrollJank(metric: String, content: @Composable () -> Unit) {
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
        SystemClock.sleep(1_000)

        collecting = true
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.onNodeWithTag(TAG).performTouchInput { swipeUp(durationMillis = 400) }
        compose.waitForIdle()
        SystemClock.sleep(250)
        collecting = false
        window.removeOnFrameMetricsAvailableListener(listener)

        val ms = durations.map { it / 1_000_000.0 }.sorted()
        if (ms.isEmpty()) {
            println("DEVICE_SCROLL $metric frames=0")
            return
        }
        val slow = ms.count { it > 33.34 }
        val p50 = ms[ms.size / 2]
        val p90 = ms[((ms.size - 1) * 0.9).toInt()]
        println(
            "DEVICE_SCROLL $metric frames=${ms.size} slow=$slow (%.2f%%) p50=%.1fms p90=%.1fms max=%.1fms"
                .format(100.0 * slow / ms.size, p50, p90, ms.last())
        )
        DeviceRenderReport.record(metric, "%.2f".format(100.0 * slow / ms.size), "percent>33ms", "device-framemetrics", "frames=${ms.size}")
        DeviceRenderReport.record("${metric}_p50", "%.1f".format(p50), "ms", "device-framemetrics", "frames=${ms.size}")
        DeviceRenderReport.record("${metric}_p90", "%.1f".format(p90), "ms", "device-framemetrics", "frames=${ms.size}")
    }

    private companion object {
        const val TAG = "row-layers-scroll"
    }
}
