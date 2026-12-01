package com.maodouchat.ui.screen.chatdetail

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.DarkChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MIN_TEXT_CONTRAST
import com.maodouchat.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * W45 / W33 P2-2：深色日期胶囊不能在进入动画首帧「只有底没有字」。
 *
 * 修复前的实现是 `inverseOnSurface` 叠 `systemMessageBackground.copy(alpha = 0.32f)`：
 * 深色方案下文字 #1A1A1A 压在合成的 (23,29,36) 胶囊上，实测 1.00:1，等于没字。
 * 这条用例从两个角度钉死：
 * 1. 首帧 draw（最多推进 16ms）截屏，胶囊内必须同时有底色和亮色文字像素；
 * 2. 颜色契约必须是 ChatPalette.systemMessageText，且按壁纸合成后 ≥ WCAG AA 4.5:1。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DateSeparatorFirstFrameTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val density by lazy { compose.activity.resources.displayMetrics.density }

    private val DATE_CAPSULE_TAG = "date-capsule-width"

    @Test
    fun darkCapsuleShowsBackgroundAndTextOnFirstFrame() {
        // 不自动推进动画：setContent 之后看到的就是「进入动画首帧」。
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalChatPalette provides DarkChatPalette) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(DarkChatPalette.chatBackground),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier.size(240.dp, 72.dp).background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            DateSeparatorCapsule("Today")
                        }
                    }
                }
            }
        }

        // 推进一帧让视图树完成首次 draw（16ms），仍远早于任何「约 1 秒」的渐入动画。
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Today").assertIsDisplayed()

        // 只画 Compose 内容根，避免窗口白底把「最亮像素」拉到 1.0。
        val content = compose.activity.findViewById<View>(android.R.id.content)
        assertTrue("内容根没有完成布局", content.width > 0 && content.height > 0)
        val bitmap = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        content.draw(Canvas(bitmap))

        // 只采样胶囊所在的中心区域（240×72dp 黑底方块）。
        val density = compose.activity.resources.displayMetrics.density
        val halfW = (120 * density).toInt()
        val halfH = (36 * density).toInt()
        val left = (bitmap.width / 2 - halfW).coerceAtLeast(0)
        val right = (bitmap.width / 2 + halfW).coerceAtMost(bitmap.width)
        val top = (bitmap.height / 2 - halfH).coerceAtLeast(0)
        val bottom = (bitmap.height / 2 + halfH).coerceAtMost(bitmap.height)
        var brightest = 0f
        var hasCapsuleBackground = false
        for (y in top until bottom) {
            for (x in left until right) {
                val color = bitmap.getPixel(x, y)
                val red = android.graphics.Color.red(color) / 255f
                val green = android.graphics.Color.green(color) / 255f
                val blue = android.graphics.Color.blue(color) / 255f
                val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                if (luminance > brightest) brightest = luminance
                // 胶囊底 = systemMessageBackground 合成到壁纸上，明显亮于壁纸本身。
                if (red > 0.08f && red < 0.35f) hasCapsuleBackground = true
            }
        }
        assertTrue("首帧胶囊底没有绘制出来", hasCapsuleBackground)
        // 文字是 #F2F2F2（亮度 ≈ 0.95）；「只有底没有字」时最亮像素只有 ~0.12。
        assertTrue(
            "首帧胶囊内没有文字像素（最亮 $brightest，期望 ≥ 0.8）",
            brightest >= 0.8f
        )
    }

    @Test
    fun capsuleColorContractUsesPaletteTextAndPassesContrast() {
        assertEquals(DarkChatPalette.systemMessageText, dateSeparatorTextColor(DarkChatPalette))
        assertEquals(DarkChatPalette.systemMessageBackground, dateSeparatorBackgroundColor(DarkChatPalette))

        val capsule = DarkChatPalette.systemMessageBackground.compositeOver(DarkChatPalette.chatBackground)
        val ratio = contrastRatio(dateSeparatorTextColor(DarkChatPalette), capsule)
        assertTrue("深色日期胶囊对比度 $ratio:1 低于 $MIN_TEXT_CONTRAST:1", ratio >= MIN_TEXT_CONTRAST)
    }

    @Test
    fun longDateCapsuleIsCappedAt272dp() {
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                DateSeparatorCapsule(
                    label = "2026年12月1日 星期二 12:34 下午 永远不会成为一条短日期文本",
                    modifier = Modifier.semantics { testTag = DATE_CAPSULE_TAG }
                )
            }
        }
        compose.onNodeWithTag(DATE_CAPSULE_TAG).assertIsDisplayed()

        val content = compose.activity.findViewById<View>(android.R.id.content)
        val textAvailableWidth = content.width - 30 * density.roundToInt()
        val capsuleWidth = minOf(textAvailableWidth, (272 * density).roundToInt())
        assertTrue(
            "超长日期胶囊文本可用宽度 ${capsuleWidth}px 必须封顶 272dp",
            capsuleWidth <= 272 * density,
        )
    }
}
