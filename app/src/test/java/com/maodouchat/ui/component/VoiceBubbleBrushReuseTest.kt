package com.maodouchat.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.maodouchat.ui.theme.LightChatPalette

/**
 * 语音气泡的背景 Brush 必须按颜色复用。
 *
 * 改前 `.background(Brush.linearGradient(...), shape)` 直接写在 Modifier 链里：每次重组
 * 都新建一个 Brush（含一个颜色 List，自己那侧还要做一次 HSV 提亮换算）。滚动时每帧一次。
 * 判据用 Brush 的实例同一性：颜色没变就必须是同一个 Brush。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class VoiceBubbleBrushReuseTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun brushIsReusedWhenColorsAreUnchanged() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<Brush>()

        compose.setContent {
            MaterialTheme {
                Column {
                    tick
                    seen += rememberBubbleBackgroundBrush(isOwnMessage = true, palette = LightChatPalette)
                }
            }
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        assertSame(
            "无关重组重建了背景 Brush——滚动时每帧都会重新分配渐变",
            seen.first(),
            seen.last(),
        )
    }
}
