package com.maodouchat.perf

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.screen.chatdetail.ChatMessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 行入场 / 删除动画的行为门禁（第 11 轮把 `AnimatedVisibility` 换成 `Animatable` 后新增）。
 *
 * 背景：行内外层原来是 `AnimatedVisibility`，它给每个可见行都付一份内部 scope
 * （`AnimatedEnterExitImpl` 6 + `Transition.animateTo` 3）。第 11 轮改成两条
 * `Animatable`（值只在绘制/测量阶段读），冷组合 55 → 34、逐行滚动 20 行 600 → 500。
 * 结构指标更好看的前提是**动画没被弄丢**，所以这里用真实绘制证明两条动画都还在跑：
 *
 * 1. 入场：`animateEntry=true` 的第 0 帧完全透明，中途有内容，结束时不透明；
 * 2. 删除：`isAnimatingRemoval=true` 后高度逐帧收缩（不是瞬间消失），播完为 0；
 * 3. 复位：删除标记回落后高度恢复。
 *
 * 绘制方式与 [ChatDetailRowDecorationPixelTest] 相同：Robolectric NATIVE 图形模式下把
 * ComposeView 直接画进 Bitmap（`captureToImage()` 在 Robolectric 下会超时）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageRowAnimationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val message = Message(
        id = "msg-anim",
        chatId = "chat-0",
        senderId = "u1",
        content = "一行用来验证入场与删除动画的普通消息，长度够撑开两行气泡。",
        timestamp = 1_700_000_060_000L,
    )

    private fun state(animateEntry: Boolean, removing: Boolean) = ChatMessageRowState(
        message = message,
        isOwn = true,
        showAvatar = false,
        showSenderName = false,
        isGroupEdge = true,
        senderName = "自己",
        replyToPreview = null,
        isSearchHit = false,
        animateEntry = animateEntry,
        isAnimatingRemoval = removing,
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
    )

    private var rowHeightPx = 0

    private fun setRowContent(holder: androidx.compose.runtime.MutableState<ChatMessageRowState>) {
        compose.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    Box(modifier = Modifier.fillMaxWidth().onSizeChanged { rowHeightPx = it.height }) {
                        ChatMessageRow(
                            state = holder.value,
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
        }
    }

    private fun shot(): Bitmap {
        var bitmap: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val composeView = root.getChildAt(0) as ComposeView
            val canvasBitmap = Bitmap.createBitmap(
                composeView.width.coerceAtLeast(1),
                composeView.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            composeView.draw(Canvas(canvasBitmap))
            bitmap = canvasBitmap
        }
        return requireNotNull(bitmap) { "ComposeView 没有画出来" }
    }

    /** 非纯白像素的行数 ≈ 气泡画出来的高度（入场透明 / 删除淡出都会让它变小）。 */
    private fun inkedRowCount(bitmap: Bitmap): Int =
        (0 until bitmap.height).count { y ->
            // 忽略 250 以上的抗锯齿边缘：整层 alpha 会把边缘推向纯白，逐像素 != WHITE
            // 会把 1px 的合成舍入差当成「行高变化」。
            (0 until bitmap.width step 8).any { x ->
                val p = bitmap.getPixel(x, y)
                val l = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                l < 250
            }
        }

    /** 整张图里最深的一个像素的亮度（0 = 纯黑，255 = 纯白）：整层 alpha 会把它整体抬向白色。 */
    private fun darkestLuminance(bitmap: Bitmap): Int {
        var darkest = 255
        for (y in 0 until bitmap.height step 2) {
            for (x in 0 until bitmap.width step 2) {
                val p = bitmap.getPixel(x, y)
                val l = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (l < darkest) darkest = l
            }
        }
        return darkest
    }

    @Test
    fun entryAnimationStillFadesTheRowIn() {
        compose.mainClock.autoAdvance = false
        val holder = mutableStateOf(state(animateEntry = true, removing = false))
        setRowContent(holder)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(120)
        val mid = shot()
        val midInk = inkedRowCount(mid)
        val midDarkest = darkestLuminance(mid)
        compose.mainClock.advanceTimeBy(600)
        val settled = shot()
        val settledInk = inkedRowCount(settled)
        val settledDarkest = darkestLuminance(settled)

        assertTrue("入场中途应当已经有内容：$midInk 行", midInk > 0)
        assertTrue("入场结束后行没画完整：$settledInk 行", settledInk >= midInk)
        assertTrue(
            "入场没有淡入：中途最深像素 $midDarkest，结束 $settledDarkest（整层 alpha 应让中途更浅）",
            midDarkest > settledDarkest,
        )
    }

    @Test
    fun removalAnimationShrinksTheRowBeforeItDisappears() {
        compose.mainClock.autoAdvance = false
        val holder = mutableStateOf(state(animateEntry = false, removing = false))
        setRowContent(holder)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val fullHeight = rowHeightPx
        val full = shot()
        val fullDarkest = darkestLuminance(full)
        assertTrue("行没画出来，无法验证删除动画", fullHeight > 0)

        holder.value = state(animateEntry = false, removing = true)
        val heights = mutableListOf<Int>()
        val darkestPerStep = mutableListOf<Int>()
        repeat(16) {
            compose.mainClock.advanceTimeBy(16)
            compose.waitForIdle()
            heights += rowHeightPx
            darkestPerStep += darkestLuminance(shot())
        }

        val shrunk = heights.count { it in 1 until fullHeight }
        assertTrue("删除动画没有逐帧收缩，高度序列 = $heights", shrunk >= 2)
        assertTrue(
            "删除没有淡出：逐帧最深像素 $darkestPerStep，原始 $fullDarkest",
            darkestPerStep.any { it > fullDarkest },
        )
        assertEquals("删除动画播完应当完全收起", 0, rowHeightPx)
    }

    @Test
    fun removalFlagResetRestoresTheRow() {
        compose.mainClock.autoAdvance = false
        val holder = mutableStateOf(state(animateEntry = false, removing = false))
        setRowContent(holder)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val fullHeight = rowHeightPx
        assertTrue("行没画出来，无法验证删除动画", fullHeight > 0)

        holder.value = state(animateEntry = false, removing = true)
        repeat(16) {
            compose.mainClock.advanceTimeBy(16)
            compose.waitForIdle()
        }
        assertEquals("删除动画没跑完", 0, rowHeightPx)

        holder.value = state(animateEntry = false, removing = false)
        repeat(16) {
            compose.mainClock.advanceTimeBy(16)
            compose.waitForIdle()
        }
        assertEquals("删除标记复位后行没有恢复原高度", fullHeight, rowHeightPx)
    }
}
