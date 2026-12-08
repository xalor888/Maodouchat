package com.maodouchat.ui.screen.settings

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.MaodouchatTheme
import ui.feice.mochi.list.MochiListDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 第 22 轮诊断：同一通知行 Robolectric 57.33dp vs 设备 71.62dp 的根因守卫。
 *
 * 结论（详见 `docs/telegram-parity.md` 第 22 轮与 `docs/render-performance.md` §18）：
 *
 * - 默认 LEGACY 图形模式下，Robolectric 的 `Paint` 不做真实字体度量：
 *   `fontMetrics` 全 0、`measureText` 与 `textSize` 无关（14sp 与 52sp 都返回同一宽度）。
 *   Compose 由此退化：任意字号的文本节点都变成 35px 高、约 5px 宽的盒。
 *   Mochi 行 = 2×35px + 4dp 间距 + 30dp 内边距 = **57.33dp**（在 xxhdpi 的 3.0 密度下）。
 *   换成 420dpi（2.625）后同一行变成 60.57dp——变化只来自 35px 的密度换算，
 *   文本盒本身的像素高度始终是 35px，与字号、字体缩放无关。
 * - `@GraphicsMode(NATIVE)` + 设备同密度 `420dpi` 走真实字体度量，
 *   Latin 文本复现设备到 0.01dp：**71.61905dp**，标题 19.81dp、副标题 17.90dp。
 * - CJK 文本在 JVM 上因字体回退到 Noto Sans CJK，行盒比同字号的 JVM 英文高
 *   （20sp 行盒 66px vs 英文 52px）；设备侧本轮只测了英文文案，没有 CJK 设备值，
 *   所以 CJK 测出来的 81.52dp 不能当设备值。
 *
 * 因此：依赖文本行高的几何量必须用 NATIVE + 设备 dpi，
 * 且只能断言「与设备等值」于 Latin 文案（即现行设置页的英文默认文案）。
 */
@RunWith(AndroidJUnit4::class)
class SettingsRowTextMetricsDiagnosticTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `native paint metrics scale with text size`() {
        val widths = listOf(14f, 16f, 52f).map { size ->
            Paint().apply {
                textSize = size
                typeface = Typeface.DEFAULT
            }.measureText("Message sounds")
        }
        val heights = listOf(14f, 16f, 52f).map { size ->
            Paint().apply {
                textSize = size
                typeface = Typeface.DEFAULT
            }.let { it.fontMetrics.descent - it.fontMetrics.ascent }
        }
        println("NATIVE paint widths=$widths heights=$heights")
        assertTrue("native 模式下宽度必须随字号增长：$widths", widths[2] > widths[1] && widths[1] > widths[0])
        assertEquals("14sp 与 52sp 的字体盒高度应约为 3.7 倍", 3.7f, heights[2] / heights[0], 0.15f)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `legacy paint metrics ignore text size`() {
        val widths = listOf(14f, 16f, 52f).map { size ->
            Paint().apply {
                textSize = size
                typeface = Typeface.DEFAULT
            }.measureText("Message sounds")
        }
        val heights = listOf(14f, 16f, 52f).map { size ->
            Paint().apply {
                textSize = size
                typeface = Typeface.DEFAULT
            }.let { it.fontMetrics.descent - it.fontMetrics.ascent }
        }
        println("LEGACY paint widths=$widths heights=$heights")
        assertEquals("LEGACY 下宽度与字号无关（同一常量）", widths[0], widths[2], 0.0f)
        assertEquals("LEGACY 下 fontMetrics 全 0", 0.0f, heights[0], 0.0f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `native english notification row reproduces the device 71_62dp`() {
        compose.setContent {
            MaodouchatTheme(darkTheme = false) {
                Column(Modifier.width(360.dp)) {
                    SwitchRow(
                        title = "Message sounds",
                        subtitle = "Play a sound for new messages",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("switchRow"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val row = compose.onNodeWithTag("switchRow").getUnclippedBoundsInRoot()
        val height = (row.bottom - row.top).value
        println("NATIVE english switch row = ${height}dp")
        // 设备（1080×2424 / 420dpi）：188px ÷ 2.625 = 71.62dp，容差取 uiautomator 的 1px 取整。
        assertEquals("与设备 71.62dp 同口径", 71.61905f, height, 0.4f)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `legacy notification row ignores density and text size`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    SwitchRow(
                        title = "新消息",
                        subtitle = "接收新消息通知",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("switchRow"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val row = compose.onNodeWithTag("switchRow").getUnclippedBoundsInRoot()
        val height = (row.bottom - row.top).value
        println("LEGACY switch row = ${height}dp")
        // LEGACY 的文本盒恒为 35px（与字号无关），换算成 dp 只随 density 变：
        // 420dpi（2.625）→ 35/2.625×2 + 4 + 30 = 60.57dp；xxhdpi（3.0）→ 57.33dp。
        assertEquals(60.571f, height, 0.05f)
    }

    /**
     * 把 22.2(4)/(5) 里引用的 Mochi 常量钉成 JVM 断言，避免只凭字节码解读。
     * 来源：`io.github.feice11:mochi-compose:0.3.0` 的 `MochiListDefaults`。
     */
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `mochi row defaults are 52dp min, 15dp vertical padding, 4dp supporting gap`() {
        assertEquals(52f, MochiListDefaults.RowMinHeight.value, 0.01f)
        assertEquals(15f, MochiListDefaults.RowVerticalPadding.value, 0.01f)
        assertEquals(4f, MochiListDefaults.SupportingTextGap.value, 0.01f)
    }
}
