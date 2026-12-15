package com.maodouchat.ui.component

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 源码契约：五种气泡的状态行与引用块统一走 `UnifiedBubbleChrome`，
 * 且气泡布局里不再有逐行动画驱动（`animate*AsState` / `rememberInfiniteTransition`）。
 *
 * 动效改为列表级单一驱动（`BubbleMotion`）+ 行级单一入场 `Animatable`：
 * - `ChatDetailTimelineSection` 只创建一条 infinite transition；
 * - `ChatMessageRow` 只下发一个入场进度；
 * - 各气泡只在 `graphicsLayer` 绘制阶段读值。
 */
class BubbleChromeUnificationTest {

    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val componentDir = repoRoot.resolve("app/src/main/java/com/maodouchat/ui/component")
    private val chatDetailDir = repoRoot.resolve("app/src/main/java/com/maodouchat/ui/screen/chatdetail")

    /** 五种消息类型（另含视频/位置，同一套 chrome）。 */
    private val bubbleRenderers = listOf(
        "TextMessageBubble.kt",
        "MediaImageVideoBubbles.kt",
        "MediaVideoBubble.kt",
        "MediaVoiceBubble.kt",
        "StickerBubble.kt",
        "FileMessageRenderer.kt",
        "MediaLocationStickerBubbles.kt",
    )

    private fun read(dir: File, name: String): String = dir.resolve(name).readText()

    @Test
    fun `every bubble renderer uses the unified status row and quote block`() {
        bubbleRenderers.forEach { name ->
            val source = read(componentDir, name)
            assertTrue("$name 状态行必须走 BubbleFooterMetaRow", source.contains("BubbleFooterMetaRow("))
            assertTrue("$name 引用块必须走 BubbleReplyQuoteBlock", source.contains("BubbleReplyQuoteBlock("))
        }
    }

    @Test
    fun `forked quote block file is removed`() {
        assertFalse(
            "分叉的 ReplyQuoteBlock.kt 应已删除",
            componentDir.resolve("ReplyQuoteBlock.kt").exists(),
        )
    }

    @Test
    fun `bubble layout has no per-row animate as state drivers`() {
        val forbidden = listOf(
            "animateFloatAsState",
            "animateColorAsState",
            "animateDpAsState",
            "animateIntAsState",
            "rememberInfiniteTransition",
            "rememberMotionPulse",
        )
        (bubbleRenderers + listOf("MessageStatusIcon.kt", "UnifiedBubbleChrome.kt")).forEach { name ->
            val source = read(componentDir, name)
            forbidden.forEach { symbol ->
                assertFalse(
                    "$name 不应在气泡布局里使用 $symbol（应改为 graphicsLayer + 单一驱动）",
                    source.contains(symbol),
                )
            }
        }
    }

    @Test
    fun `timeline owns exactly one list level animation driver`() {
        val source = read(chatDetailDir, "ChatDetailTimelineSection.kt")
        assertEquals(
            "整条时间线只允许一条 infinite transition",
            1,
            Regex("""rememberMotionPulse\(""").findAll(source).count(),
        )
        assertTrue("时间线必须下发 LocalBubbleMotion", source.contains("LocalBubbleMotion provides"))
        assertTrue("时间线必须构造 BubbleMotionState", source.contains("BubbleMotionState("))
    }

    @Test
    fun `message row passes the single entry progress to bubbles`() {
        val source = read(chatDetailDir, "ChatMessageRow.kt")
        assertTrue("行必须把单一入场进度传给气泡", source.contains("entryProgress = { entryProgress.value }"))
        assertFalse("行内不应再新增 composition-local 动画状态", source.contains("LocalBubbleEntryProgress"))
    }
}
