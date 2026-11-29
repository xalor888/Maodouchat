package com.maodouchat.ui.theme

import androidx.compose.ui.graphics.Color
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.theme.SentBubbleSpec
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// fuzz 第二百二十二块：ThemeStyle 的 WCAG 对比度与气泡配色。oracle 把
// 相对亮度公式逐字转录（Float 运算顺序与生产一致）；Color 的通道取
// 值按 ARGB 长整型的字节算，生产侧 Color 红绿蓝就是这三个字节。

// ---------- oracle ----------

// 相对亮度（WCAG）：线性段阈值 0.03928，幂段用 exp(2.4 * ln())。
private fun linOracle222c(channel: Float): Float =
    if (channel <= 0.03928f) channel / 12.92f
    else exp(2.4f * ln((channel + 0.055f) / 1.055f))

private fun luminanceOracle222c(argb: Long): Float {
    val red = ((argb shr 16) and 0xFFL).toFloat() / 255f
    val green = ((argb shr 8) and 0xFFL).toFloat() / 255f
    val blue = (argb and 0xFFL).toFloat() / 255f
    return 0.2126f * linOracle222c(red) + 0.7152f * linOracle222c(green) + 0.0722f * linOracle222c(blue)
}

private fun contrastOracle222c(fg: Long, bg: Long): Float {
    val l1 = luminanceOracle222c(fg)
    val l2 = luminanceOracle222c(bg)
    return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
}

private fun resolveOracle222c(spec: SentBubbleSpec?, userCustomized: Boolean, userColor: Long): SentBubbleColors {
    if (spec != null && !userCustomized) {
        return SentBubbleColors(spec.color, spec.content, spec.contentSecondary)
    }
    val darkTextContrast = contrastOracle222c(0xFF212121, userColor)
    val whiteTextContrast = contrastOracle222c(0xFFFFFFFF, userColor)
    return if (darkTextContrast >= whiteTextContrast && darkTextContrast >= MIN_TEXT_CONTRAST) {
        SentBubbleColors(Color(userColor), Color(0xFF212121), Color(0x99212121))
    } else if (whiteTextContrast >= MIN_TEXT_CONTRAST) {
        SentBubbleColors(Color(userColor), TextWhite, TextWhiteSecondary)
    } else {
        if (darkTextContrast >= whiteTextContrast) {
            SentBubbleColors(Color(userColor), Color(0xFF212121), Color(0x99212121))
        } else {
            SentBubbleColors(Color(userColor), TextWhite, TextWhiteSecondary)
        }
    }
}

private fun accentOracle222c(id: String, dark: Boolean): Color? = when (id) {
    "blue" -> if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    "green" -> if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    "purple" -> if (dark) Color(0xFFA78BFA) else Color(0xFF8B5CF6)
    "orange" -> if (dark) Color(0xFFFF9F0A) else Color(0xFFF97316)
    "pink" -> if (dark) Color(0xFFF472B6) else Color(0xFFEC4899)
    "red" -> if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    "teal" -> if (dark) Color(0xFF22D3EE) else Color(0xFF06B6D4)
    else -> null
}

private fun shapesOracle222c(styleId: String, family: ThemeFamily): BubbleShapes {
    if (styleId == "round") return BUBBLE_SHAPE_ROUND
    if (styleId == "tg" || family.isTelegram) return BUBBLE_SHAPE_TG
    return BUBBLE_SHAPE_DEFAULT
}

private fun randomArgb222c(r: Random): Long =
    (r.nextInt(256).toLong() shl 24) or (r.nextInt(256).toLong() shl 16) or
        (r.nextInt(256).toLong() shl 8) or r.nextInt(256).toLong()

private val ACCENT_IDS_222C = listOf("blue", "green", "purple", "orange", "pink", "red", "teal")
private val STYLE_IDS_222C = listOf("round", "tg", "default", "", "ROUND", "x")
private val FAMILIES_222C = ThemeFamily.entries

class ThemeStyleFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(222301)
        repeat(300) {
            val fg = randomArgb222c(r)
            val bg = randomArgb222c(r)
            val want = contrastOracle222c(fg, bg)
            val got = contrastRatio(Color(fg), Color(bg))
            assertEquals(want, got, 1e-4f, "contrast fg=$fg bg=$bg")
            assertTrue(got in 1.0f..21.0001f, "contrast range fg=$fg bg=$bg got=$got")

            val user = randomArgb222c(r)
            val spec = if (r.nextFloat() < 0.4f) {
                SentBubbleSpec(Color(randomArgb222c(r)), Color(randomArgb222c(r)), Color(randomArgb222c(r)))
            } else {
                null
            }
            val customized = r.nextBoolean()
            // 阈值附近的用例跳过：Float 与 oracle 的微小舍入可能翻转分支。
            val dark = contrastOracle222c(0xFF212121, user)
            val white = contrastOracle222c(0xFFFFFFFF, user)
            if (abs(dark - MIN_TEXT_CONTRAST) < 0.05f || abs(white - MIN_TEXT_CONTRAST) < 0.05f ||
                abs(dark - white) < 0.05f
            ) {
                return@repeat
            }
            assertEquals(
                resolveOracle222c(spec, customized, user),
                resolveSentBubble(spec, customized, Color(user)),
                "resolve spec=$spec customized=$customized user=$user",
            )

            val id = (ACCENT_IDS_222C + listOf("none", "", "BLUE", "blue ")).random(r)
            val darkMode = r.nextBoolean()
            assertEquals(accentOracle222c(id, darkMode), accentFor(id, darkMode), "accent id=$id dark=$darkMode")

            val style = STYLE_IDS_222C.random(r)
            val family = FAMILIES_222C.random(r)
            assertSame(shapesOracle222c(style, family), bubbleShapesFor(style, family), "shapes style=$style family=$family")
        }
    }

    @Test
    fun boundaryCases() {
        val edgeColors = listOf(
            0xFF000000L, 0xFFFFFFFFL, 0xFF808080L, 0xFF212121L,
            0xFF7F7F7FL, 0xFF010101L, 0xFFFEFEFEL,
            0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL, 0xFF00FFFFL,
            0xFFFF00FFL, 0xFFFFFF00L,
            // 通道字节 10（0.0392，线性段）与 11（0.0431，幂段）正好跨过 0.03928 阈值。
            0xFF0A0A0AL, 0xFF0B0B0BL, 0xFF0AFF0AL, 0xFF0BFF0BL,
            0x00000000L, 0x00FFFFFFL,
        )
        val r = Random(222302)
        repeat(200) { i ->
            val fg = edgeColors[i % edgeColors.size]
            val bg = randomArgb222c(r)
            val want = contrastOracle222c(fg, bg)
            val got = contrastRatio(Color(fg), Color(bg))
            assertEquals(want, got, 1e-4f, "boundary contrast fg=$fg bg=$bg")
            assertTrue(got in 1.0f..21.0001f, "boundary contrast range fg=$fg bg=$bg got=$got")
        }
        for (id in ACCENT_IDS_222C) {
            for (dark in listOf(false, true)) {
                assertEquals(accentOracle222c(id, dark), accentFor(id, dark), "boundary accent id=$id dark=$dark")
            }
        }
        for (id in listOf("", "BLUE", "none", "blue ")) {
            assertNull(accentFor(id, false), "boundary accent unknown id=$id")
        }
        for (style in STYLE_IDS_222C) {
            for (family in FAMILIES_222C) {
                assertSame(shapesOracle222c(style, family), bubbleShapesFor(style, family), "boundary shapes style=$style family=$family")
            }
        }
    }

    @Test
    fun pinnedCases() {
        // 黑白对比 21:1，同色 1:1。
        assertEquals(21.0f, contrastRatio(Color(0xFF000000), Color(0xFFFFFFFF)), 1e-4f)
        assertEquals(1.0f, contrastRatio(Color(0xFF336699), Color(0xFF336699)), 1e-4f)
        // 白与深灰墨字约 16.1:1。
        assertEquals(
            contrastOracle222c(0xFFFFFFFF, 0xFF212121),
            contrastRatio(Color(0xFFFFFFFF), Color(0xFF212121)), 1e-4f,
        )
        // alpha 不影响亮度：只改透明度，对比度不变。
        assertEquals(
            contrastRatio(Color(0xFFFF0000), Color(0xFFFFFFFF)),
            contrastRatio(Color(0x00FF0000), Color(0xFFFFFFFF)), 1e-4f,
        )
        // 通道 10/11 跨线性阈值：oracle 与生产一致。
        assertEquals(
            contrastOracle222c(0xFF0A0A0A, 0xFFFFFFFF),
            contrastRatio(Color(0xFF0A0A0A), Color(0xFFFFFFFF)), 1e-4f,
        )
        assertEquals(
            contrastOracle222c(0xFF0B0B0B, 0xFFFFFFFF),
            contrastRatio(Color(0xFF0B0B0B), Color(0xFFFFFFFF)), 1e-4f,
        )
        // 主题接管：未自定义时原样返回 spec。
        val spec = SentBubbleSpec(Color(0xFFEFFDDE), Color(0xFF212121), Color(0x99212121))
        assertEquals(
            SentBubbleColors(Color(0xFFEFFDDE), Color(0xFF212121), Color(0x99212121)),
            resolveSentBubble(spec, false, Color(0xFF007AFF)),
        )
        // 自定义后 spec 不再生效，走对比度分支：白气泡配深字。
        assertEquals(
            SentBubbleColors(Color(0xFFFFFFFF), Color(0xFF212121), Color(0x99212121)),
            resolveSentBubble(spec, true, Color(0xFFFFFFFF)),
        )
        // 黑气泡配白字。
        assertEquals(
            SentBubbleColors(Color(0xFF000000), TextWhite, TextWhiteSecondary),
            resolveSentBubble(null, false, Color(0xFF000000)),
        )
        // 白气泡配深字。
        assertEquals(
            SentBubbleColors(Color(0xFFFFFFFF), Color(0xFF212121), Color(0x99212121)),
            resolveSentBubble(null, false, Color(0xFFFFFFFF)),
        )
        // 中灰气泡：两边都不到 4.5，取对比度更高的一侧（深字）。
        assertEquals(
            SentBubbleColors(Color(0xFF808080), Color(0xFF212121), Color(0x99212121)),
            resolveSentBubble(null, false, Color(0xFF808080)),
        )
        // 强调色表。
        assertEquals(Color(0xFF007AFF), accentFor("blue", false))
        assertEquals(Color(0xFF0A84FF), accentFor("blue", true))
        assertNull(accentFor("none", false))
        // 圆角风格选择。
        assertSame(BUBBLE_SHAPE_ROUND, bubbleShapesFor("round", ThemeFamily.MAODOU))
        assertSame(BUBBLE_SHAPE_TG, bubbleShapesFor("tg", ThemeFamily.MAODOU))
        assertSame(BUBBLE_SHAPE_TG, bubbleShapesFor("default", ThemeFamily.TG_CLASSIC))
        assertSame(BUBBLE_SHAPE_DEFAULT, bubbleShapesFor("default", ThemeFamily.MAODOU))
    }
}
