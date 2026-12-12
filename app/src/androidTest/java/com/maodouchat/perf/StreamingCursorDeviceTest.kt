package com.maodouchat.perf

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.screen.ai.AgentStreamingBubble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 流式光标的设备目检（第 6 轮欠账）。
 *
 * 目的不是「看它好看」，而是回答一个问题：**光标闪烁时会不会带着整段文本一起重画/重排？**
 * 做法：
 * 1. 关掉自动时钟，渲染真实的 [AgentStreamingBubble]；
 * 2. 在光标最暗（t=0）与最亮（t=600ms）各截一帧；
 * 3. 逐像素比较两帧：差异必须**只**落在末尾光标那一列矩形里，文本其他像素必须完全相同。
 *
 * 这与 `AgentStreamingCursorDrawTest`（JVM：alpha 写 30 次 scope 进入 = 0）互补：
 * 那个证明「没有重组/重排」，这个证明「可见变化确实只在光标列」。
 */
@RunWith(AndroidJUnit4::class)
class StreamingCursorDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test
    fun cursorBlinkChangesOnlyTheCaretColumn() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        AgentStreamingBubble("streaming answer with a caret")
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(16)
        val dim = compose.onRoot().captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(600)
        val bright = compose.onRoot().captureToImage().asAndroidBitmap()

        save(dim, "streaming-cursor-dim.png")
        save(bright, "streaming-cursor-bright.png")

        val diff = diffBounds(dim, bright)
        println("DEVICE_CURSOR diff=${diff.count}px bounds=${diff.left},${diff.top}..${diff.right},${diff.bottom}")
        DeviceRenderReport.record("streaming_cursor_diff_px", diff.count, "px", "device-capture", "dim vs bright")
        DeviceRenderReport.record(
            "streaming_cursor_diff_width",
            diff.right - diff.left,
            "px",
            "device-capture",
            "bounding box width",
        )

        assertTrue("光标明暗两帧必须有可见差异（否则没有采到光标）", diff.count > 0)
        assertTrue(
            "光标差异宽度 ${diff.right - diff.left}px 超出光标列（应 ≤ 8px）",
            diff.right - diff.left <= 8,
        )
        assertEquals(
            "文本区域必须逐像素相同：差异应全部落在光标矩形内，实际高 ${diff.bottom - diff.top}px",
            diff.heightOk,
            true,
        )
    }

    private data class Diff(val count: Int, val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val heightOk: Boolean get() = bottom - top in 1..80
    }

    private fun diffBounds(a: Bitmap, b: Bitmap): Diff {
        var count = 0
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        val width = minOf(a.width, b.width)
        val height = minOf(a.height, b.height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) {
                    count++
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (count == 0) return Diff(0, 0, 0, 0, 0)
        return Diff(count, left, top, right, bottom)
    }

    private fun save(bitmap: Bitmap, name: String) {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "render-r7").apply { mkdirs() }
        File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
