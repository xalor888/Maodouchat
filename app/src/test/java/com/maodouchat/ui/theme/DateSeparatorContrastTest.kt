package com.maodouchat.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * W35a：聊天详情「日期分隔胶囊」的文字/底色对比度契约。
 *
 * 修复前 `ChatDetailTimelineItems.kt` 用的是 `inverseOnSurface`（浅色方案下近白
 * `0xFFF5F5F5`）配 `systemMessageBackground.copy(alpha = 0.32f)`（≈12% 不透明度），
 * 实测只有 1.15:1。现在改为 `systemMessageText` 配 `systemMessageBackground`
 * （后者自带 alpha，不再二次衰减），这条用例把浅/深两套配色钉在 WCAG AA 4.5:1 上。
 */
class DateSeparatorContrastTest {

    /**
     * 把带 alpha 的前景色按 source-over 合成到不透明底色上。
     *
     * `ThemeStyle.kt` 里没有现成的合成工具（`contrastRatio` 只接受不透明色），
     * 而 `systemMessageBackground` 是 `0x99xxxxxx`——不先合成直接算亮度会得到
     * 一个与屏幕上完全不符的比值。
     */
    private fun Color.over(base: Color): Color {
        val a = alpha
        fun mix(fg: Float, bg: Float) = fg * a + bg * (1f - a)
        return Color(
            red = mix(red, base.red),
            green = mix(green, base.green),
            blue = mix(blue, base.blue),
            alpha = 1f,
        )
    }

    private fun assertReadable(paletteName: String, palette: com.maodouchat.theme.ChatPalette) {
        // 胶囊浮在壁纸上：底色 = systemMessageBackground 合成到 chatBackground。
        val capsule = palette.systemMessageBackground.over(palette.chatBackground)
        val ratio = contrastRatio(palette.systemMessageText, capsule)
        assertTrue(
            ratio >= MIN_TEXT_CONTRAST,
            "$paletteName 日期分隔胶囊对比度 ${ratio}:1 低于 WCAG AA ${MIN_TEXT_CONTRAST}:1",
        )
    }

    @Test
    fun `light date separator text is readable`() {
        assertReadable("浅色", LightChatPalette)
    }

    @Test
    fun `dark date separator text is readable`() {
        assertReadable("深色", DarkChatPalette)
    }
}
