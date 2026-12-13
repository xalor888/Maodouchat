package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.screen.chatdetail.ChatMessageRow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 滑动回复的「回弹帧」不许重组。
 *
 * 第 7 轮拿不到 RED：Robolectric 的 `swipeLeft()` 把整段拖动压进一帧。
 * 这里换成手动时钟：注入一次短拖（不过阈值）后 `mainClock.autoAdvance = false`，
 * 逐帧推进 30 × 16ms，让回弹弹簧跑完，数这 30 帧里进了多少个 `RecomposeScope`。
 *
 * 旧写法在组合期读 `displayedSwipeOffset`（算 replyProgress / 图标 scale / 图标底色），
 * 弹簧每推进一帧就重组一次整行（含整颗气泡）。新写法把这些读点全部下沉到
 * graphicsLayer / drawBehind，回弹期间应只剩 0 次。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SwipeReplyRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val message = Message(
        id = "msg-swipe",
        chatId = "chat-0",
        senderId = "u2",
        content = "滑动回复测试消息，长度够撑开一行气泡。",
        timestamp = 1_700_000_000_000L,
    )

    private fun rowState() = ChatMessageRowState(
        message = message,
        isOwn = false,
        showAvatar = true,
        showSenderName = true,
        isGroupEdge = false,
        senderName = "用户",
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
        isGroupChat = true,
    )

    private var replies = 0

    private fun setRow() {
        compose.setContent {
            MaterialTheme {
                ChatMessageRow(
                    state = rowState(),
                    onImageClick = {},
                    onVideoClick = {},
                    onReply = { replies += 1 },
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
                    modifier = Modifier.testTag(TAG),
                )
            }
        }
        compose.waitForIdle()
    }

    /** 短拖（不过 52dp 阈值）后松手，只让回弹弹簧跑。 */
    private fun dragBelowThresholdThenRelease() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(TAG).performTouchInput {
            down(center)
            advanceEventTime(16)
            moveBy(Offset(-24f, 0f))
            advanceEventTime(16)
            moveBy(Offset(-24f, 0f))
            advanceEventTime(16)
            up()
        }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test
    fun springBackFramesDoNotRecompose() {
        setRow()
        dragBelowThresholdThenRelease()

        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        repeat(30) { compose.mainClock.advanceTimeBy(16) }
        val enters = counter.scopeEnters
        counter.close()
        println("SWIPE spring-back 30 frames: enters=$enters")
        RenderReport.record("swipe_reply_springback_30_frames", enters, "scope_enters", "jvm-robolectric", "30 x 16ms after a short drag")
        assertTrue(
            "滑动回复回弹 30 帧重组了 $enters 次（上限 $SPRING_BACK_CAP）——动画值仍在组合期被读",
            enters <= SPRING_BACK_CAP,
        )
    }

    /** 下沉到绘制阶段后，手势语义不变：过阈值松手仍然触发一次回复。 */
    @Test
    fun crossingThresholdStillTriggersReply() {
        replies = 0
        setRow()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        // mdpi 下阈值 52px：拖 96px 稳过阈值。
        compose.onNodeWithTag(TAG).performTouchInput {
            down(center)
            advanceEventTime(16)
            moveBy(Offset(-48f, 0f))
            advanceEventTime(16)
            moveBy(Offset(-48f, 0f))
            advanceEventTime(16)
            up()
        }
        compose.mainClock.advanceTimeBy(16)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        println("SWIPE threshold crossing replies=$replies")
        assertTrue("过阈值松手应触发一次回复，实际 $replies", replies == 1)
    }

    /** 未过阈值松手：不触发回复。 */
    @Test
    fun belowThresholdDoesNotReply() {
        replies = 0
        setRow()
        dragBelowThresholdThenRelease()
        compose.mainClock.advanceTimeBy(600)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        println("SWIPE below threshold replies=$replies")
        assertTrue("未过阈值不应触发回复，实际 $replies", replies == 0)
    }

    private companion object {
        const val TAG = "swipe-row"
        const val SPRING_BACK_CAP = 0
    }
}
