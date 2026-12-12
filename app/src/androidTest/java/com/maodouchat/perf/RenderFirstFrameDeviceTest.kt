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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.NoMessageSelection
import com.maodouchat.ui.screen.chatlist.ChatListItem
import com.maodouchat.ui.screen.settings.SettingsScreen
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Rule
import org.junit.Test
import org.junit.FixMethodOrder
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 设备侧首帧基线（真实 RenderThread，`emulator-5556` Metal）。
 *
 * 两个读数并记：
 * - `wall`：`setContent` → `waitForIdle` 的墙钟毫秒（组合 + 布局 + 首次绘制提交）；
 * - `frame`：`Window.OnFrameMetricsAvailableListener` 收到的第一帧 `TOTAL_DURATION`。
 *
 * 只回答「这一屏首帧多长」，不回答「比上一版快多少」——版本间对比要走同一时段交替安装，
 * 见 `docs/render-performance.md` 的口径。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class RenderFirstFrameDeviceTest {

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

    /**
     * 进程内第一条用例要付类加载/JIT/字体首次解析的成本。单独跑一条不记账的预热，
     * 否则「谁先跑谁最慢」会被误读成「这一屏最慢」。
     */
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
    fun t01_chatListFirstFrame() {
        val data = chats(20)
        measureFirstFrame("chatlist_first_frame") {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(data, key = { it.id }) { chat -> ChatListItem(chat = chat, onClick = {}) }
                }
            }
        }
    }

    @Test
    fun t02_chatDetailFirstFrame() {
        val data = messages(50).reversed()
        val items = data.map { ChatItem.Msg(message = it, showAvatar = true) }
        val inputs = rowInputs(data)
        val callbacks = callbacks()
        measureFirstFrame("chatdetail_first_frame") {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                        ChatDetailTimelineItem(index = index, item = item, inputs = inputs, selection = NoMessageSelection, callbacks = callbacks)
                    }
                }
            }
        }
    }

    @Test
    fun t03_settingsFirstFrame() {
        measureFirstFrame("settings_first_frame") {
            SettingsScreen()
        }
    }

    private fun measureFirstFrame(metric: String, content: @Composable () -> Unit) {
        val window = compose.activity.window
        val latch = CountDownLatch(1)
        val firstFrameNs = AtomicLong(0L)
        val handler = Handler(Looper.getMainLooper())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (firstFrameNs.compareAndSet(0L, metrics.getMetric(FrameMetrics.TOTAL_DURATION))) {
                latch.countDown()
            }
        }
        window.addOnFrameMetricsAvailableListener(listener, handler)

        val start = SystemClock.uptimeMillis()
        compose.setContent(content)
        compose.waitForIdle()
        val wallMs = SystemClock.uptimeMillis() - start
        latch.await(3, TimeUnit.SECONDS)
        window.removeOnFrameMetricsAvailableListener(listener)

        val frameMs = firstFrameNs.get() / 1_000_000.0
        println("DEVICE_FIRST_FRAME $metric wall=${wallMs}ms frame=%.2fms".format(frameMs))
        DeviceRenderReport.record(metric, wallMs, "ms", "device-wall", "setContent..waitForIdle")
        DeviceRenderReport.record("${metric}_gpu", "%.2f".format(frameMs), "ms", "device-framemetrics", "TOTAL_DURATION")
    }
}
