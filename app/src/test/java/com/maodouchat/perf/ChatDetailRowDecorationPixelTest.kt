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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.screen.chatdetail.ChatMessageRow
import com.maodouchat.ui.theme.Primary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * 行级装饰层的**像素对齐**守卫（`docs/render-performance.md` §9.4 的风险项）。
 *
 * 第 9 轮把选中/搜索高亮的底色从 `MessageBubble` 的 `Modifier.background(color, pill)`
 * 挪到行级 `drawBehind`（`drawRoundRect(color, radius = height / 2)`）。前者是
 * `RoundedCornerShape(percent = 50)`，后者手算半径，必须逐像素确认等价：
 *
 * 1. 未选中：气泡行区间内，左侧边距**完全不着色**（旧写法 alpha=0 也不画）；
 * 2. 选中：底色 = `Primary @ 20%` 叠白（±2/255）；
 * 3. 形状仍是 pill：气泡首/末行的左边缘还在圆角外，不是满色；
 * 4. 装饰层只盖气泡，不盖下方「等待对方设备」状态行。
 *
 * 绘制方式：Robolectric 的 `captureToImage()` 走 `WindowCapture.forceRedraw` 会超时，
 * 这里在 NATIVE 图形模式下把 ComposeView 直接画进 Bitmap（真实 Skia）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDetailRowDecorationPixelTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val message = Message(
        id = "msg-deco",
        chatId = "chat-0",
        senderId = "u1",
        content = "一行用来量装饰层对齐的普通消息，长度够撑开两行气泡。",
        timestamp = 1_700_000_060_000L,
    )

    private fun state(selected: Boolean) = ChatMessageRowState(
        message = message,
        isOwn = true,
        showAvatar = false,
        showSenderName = false,
        isGroupEdge = true,
        senderName = "自己",
        replyToPreview = null,
        isSearchHit = false,
        animateEntry = false,
        isAnimatingRemoval = false,
        isSelected = selected,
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
        // 状态行常驻，用来验证装饰层不越过气泡下边界
        waitingForDevice = true,
    )

    private fun render(selected: Boolean): Bitmap {
        val holder = mutableStateOf(state(selected))
        compose.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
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
        compose.waitForIdle()
        var shot: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val composeView = root.getChildAt(0) as ComposeView
            val bitmap = Bitmap.createBitmap(composeView.width, composeView.height, Bitmap.Config.ARGB_8888)
            composeView.draw(Canvas(bitmap))
            shot = bitmap
        }
        return requireNotNull(shot) { "ComposeView 没有画出来" }
    }

    /** 气泡的纵向区间：右边缘（自身消息的气泡贴着右边）从非白变成白的那些行。 */
    private fun bubbleRows(bitmap: Bitmap): IntRange {
        val x = bitmap.width - 2
        val rows = (0 until bitmap.height).filter { bitmap.getPixel(x, it) != android.graphics.Color.WHITE }
        assertTrue("找不到气泡（右下角 $x 列全白）", rows.isNotEmpty())
        return rows.first()..rows.last()
    }

    private fun colorAt(bitmap: Bitmap, x: Int, y: Int): Color = Color(bitmap.getPixel(x, y))

    private fun blendOverWhite(color: Color, alpha: Float): Color = Color(
        red = color.red * alpha + (1f - alpha),
        green = color.green * alpha + (1f - alpha),
        blue = color.blue * alpha + (1f - alpha),
        alpha = 1f,
    )

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) <= 2f / 255f &&
            abs(a.green - b.green) <= 2f / 255f &&
            abs(a.blue - b.blue) <= 2f / 255f

    @Test
    fun unselectedRowDrawsNoDecorationInLeftMargin() {
        val bitmap = render(selected = false)
        val band = bubbleRows(bitmap)
        val tinted = (band.first..band.last).filter { bitmap.getPixel(2, it) != android.graphics.Color.WHITE }
        assertEquals("未选中时气泡行区间内左侧边距不该有着色：$tinted", emptyList<Int>(), tinted)
    }

    @Test
    fun selectedRowUsesPrimaryAtTwentyPercentAcrossFullWidth() {
        val bitmap = render(selected = true)
        val band = bubbleRows(bitmap)
        val expected = blendOverWhite(Primary, 0.20f)
        val mid = (band.first + band.last) / 2
        val actual = colorAt(bitmap, 2, mid)
        assertTrue("选中底色不符：期望 $expected，实际 $actual", close(expected, actual))
        // 横向覆盖：气泡左侧整块留白（约 60px）都是同一个底色
        val inset = colorAt(bitmap, 40, mid)
        assertTrue("装饰层横向没有铺满左侧留白：期望 $expected，实际 $inset", close(expected, inset))
    }

    @Test
    fun decorationKeepsPillCorners() {
        val bitmap = render(selected = true)
        val band = bubbleRows(bitmap)
        val expected = blendOverWhite(Primary, 0.20f)
        assertTrue(
            "气泡首行的左边缘应该在 pill 圆角外（旧 RoundedCornerShape(50%) 同款）",
            !close(expected, colorAt(bitmap, 2, band.first)),
        )
        assertTrue(
            "气泡末行的左边缘应该在 pill 圆角外",
            !close(expected, colorAt(bitmap, 2, band.last)),
        )
    }

    @Test
    fun decorationStopsAtBubbleBottom() {
        val bitmap = render(selected = true)
        val band = bubbleRows(bitmap)
        // 状态行左对齐，右侧是空白；如果装饰层越过气泡下边界，这里会被染色
        val below = (band.last + 2).coerceAtMost(bitmap.height - 1)
        assertEquals(
            "装饰层越过气泡下边界，盖到了状态行",
            android.graphics.Color.WHITE,
            bitmap.getPixel(bitmap.width - 2, below),
        )
    }
}
