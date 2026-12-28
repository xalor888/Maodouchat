package com.maodouchat.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownInlineParserTest {

    private val baseColor = Color(0xFF202124)
    private val customLinkColor = Color(0xFF1A73E8)

    private fun parse(
        text: String,
        onLinkClick: (String) -> Unit = {},
        linkColor: Color = customLinkColor,
    ): AnnotatedString = inlineMarkdown(
        text = text,
        baseColor = baseColor,
        onLinkClick = onLinkClick,
        linkColor = linkColor,
    )

    private fun styleOf(annotated: AnnotatedString, expectedText: String): SpanStyle {
        assertEquals(expectedText, annotated.text)
        assertEquals("应恰好生成一段 SpanStyle: $expectedText", 1, annotated.spanStyles.size)
        val range = annotated.spanStyles.single()
        assertEquals(0, range.start)
        assertEquals(expectedText.length, range.end)
        return range.item
    }

    @Test
    fun `all delimited rules render with exact span styles`() {
        val cases = listOf(
            "**bold**" to ("bold" to SpanStyle(fontWeight = FontWeight.Bold, color = baseColor)),
            "~~strike~~" to (
                "strike" to SpanStyle(textDecoration = TextDecoration.LineThrough, color = baseColor)
                ),
            "~~cite:ref~~" to (
                "ref" to SpanStyle(fontStyle = FontStyle.Italic, color = baseColor.copy(alpha = 0.85f))
                ),
            "~~sub:2~~" to (
                "2" to SpanStyle(
                    fontSize = 11.sp,
                    color = baseColor.copy(alpha = 0.9f),
                    baselineShift = BaselineShift(-0.25f),
                )
                ),
            "||secret||" to (
                "secret" to SpanStyle(
                    color = baseColor.copy(alpha = 0.02f),
                    background = baseColor.copy(alpha = 0.55f),
                    fontWeight = FontWeight.Medium,
                )
                ),
            "==mark==" to (
                "mark" to SpanStyle(
                    background = baseColor.copy(alpha = 0.18f),
                    color = baseColor,
                    fontWeight = FontWeight.Medium,
                )
                ),
            "++ins++" to (
                "ins" to SpanStyle(textDecoration = TextDecoration.Underline, color = baseColor)
                ),
            "^sup:3^" to (
                "3" to SpanStyle(
                    fontSize = 11.sp,
                    color = baseColor.copy(alpha = 0.9f),
                    baselineShift = BaselineShift(0.35f),
                )
                ),
            "[[chip]]" to (
                "chip" to SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    background = baseColor.copy(alpha = 0.12f),
                    color = baseColor,
                )
                ),
            "%%tag%%" to (
                "tag" to SpanStyle(
                    background = baseColor.copy(alpha = 0.16f),
                    color = baseColor,
                    fontWeight = FontWeight.Medium,
                )
                ),
            "__under__" to (
                "under" to SpanStyle(textDecoration = TextDecoration.Underline, color = baseColor)
                ),
            "`code`" to (
                "code" to SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = Color.Black.copy(alpha = 0.12f),
                    color = baseColor,
                )
                ),
            "*italic*" to (
                "italic" to SpanStyle(fontStyle = FontStyle.Italic, color = baseColor)
                ),
        )
        cases.forEach { (input, expected) ->
            val (expectedText, expectedStyle) = expected
            assertEquals("语法 $input 样式不一致", expectedStyle, styleOf(parse(input), expectedText))
        }
    }

    @Test
    fun `unclosed delimiters stay literal`() {
        val inputs = listOf(
            "**bold",
            "~~strike",
            "~~cite:ref",
            "~~sub:2",
            "||secret",
            "==mark",
            "++ins",
            "^sup:3",
            "[[chip",
            "%%tag",
            "__under",
            "`code",
            "*italic",
        )
        inputs.forEach { input ->
            val parsed = parse(input)
            assertEquals(input, parsed.text)
            assertTrue("未闭合语法不应产生 span: $input", parsed.spanStyles.isEmpty())
        }
    }

    @Test
    fun `precedence matches original scanner on overlapping prefixes`() {
        val boldThenSingleStar = parse("**foo*")
        assertEquals("*foo", boldThenSingleStar.text)
        assertEquals(1, boldThenSingleStar.spanStyles.size)
        assertEquals(1, boldThenSingleStar.spanStyles.single().start)
        assertEquals(4, boldThenSingleStar.spanStyles.single().end)
        assertEquals(FontStyle.Italic, boldThenSingleStar.spanStyles.single().item.fontStyle)

        val unclosedDoubleBracketBeforeLink = parse("[[a](https://example.com)")
        assertEquals("[a", unclosedDoubleBracketBeforeLink.text)
        assertEquals(1, unclosedDoubleBracketBeforeLink.getLinkAnnotations(0, 2).size)
        val annotation = unclosedDoubleBracketBeforeLink.getLinkAnnotations(0, 2).single()
        assertEquals(1, annotation.start)
        assertEquals(2, annotation.end)
        assertEquals("https://example.com", (annotation.item as LinkAnnotation.Clickable).tag)

        val doubleTildeSub = parse("H~~sub:2~~O")
        assertEquals("H2O", doubleTildeSub.text)
        assertEquals(BaselineShift(-0.25f), doubleTildeSub.spanStyles.single().item.baselineShift)
    }

    @Test
    fun `all empty delimited spans strip markers`() {
        listOf("****", "~~~~", "~~cite:~~", "~~sub:~~", "````".take(2)).forEach { input ->
            val parsed = parse(input)
            assertEquals("空分隔符应剥离标记: $input", "", parsed.text)
            assertEquals(1, parsed.spanStyles.size)
        }
    }

    @Test
    fun `all closed tilde tags render with exact styles and enforce non-empty body`() {
        val expectedClosed = listOf(
            "pin" to SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline, color = baseColor),
            "at" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF4FC3F7)),
            "inv" to SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFFAED581)),
            "nudge" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFFFAB91)),
            "code" to SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFF80DEEA)),
            "qr" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF81D4FA)),
            "card" to SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFFCE93D8)),
            "blur" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFFB0BEC5)),
            "dl" to SpanStyle(fontWeight = FontWeight.Medium, color = Color(0xFF90CAF9)),
            "loc" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFA5D6A7)),
            "file" to SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFFFFCC80)),
            "sec" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFFEF9A9A)),
            "wm" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFFB39DDB)),
            "img" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF80CBC4)),
            "vid" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFEF9A9A)),
            "sum" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF9FA8DA)),
            "rw" to SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFFFFE082)),
            "draft" to SpanStyle(fontStyle = FontStyle.Italic, color = baseColor.copy(alpha = 0.88f)),
            "tr" to SpanStyle(fontWeight = FontWeight.Medium, color = Color(0xFF64B5F6)),
            "poll" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF81C784)),
            "app" to SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = baseColor.copy(alpha = 0.9f)),
            "lock" to SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, color = baseColor.copy(alpha = 0.92f)),
            "warn" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFFFB74D)),
            "tip" to SpanStyle(fontWeight = FontWeight.Medium, color = baseColor.copy(alpha = 0.9f)),
            "note" to SpanStyle(fontStyle = FontStyle.Italic, color = baseColor.copy(alpha = 0.85f)),
            "abbr" to SpanStyle(fontWeight = FontWeight.SemiBold, color = baseColor.copy(alpha = 0.9f)),
        )
        assertEquals(26, expectedClosed.size)
        expectedClosed.forEach { (tag, expectedStyle) ->
            val expectedText = if (tag == "at") "@val" else "val"
            assertEquals("标签 ~$tag: 样式不一致", expectedStyle, styleOf(parse("~$tag:val~"), expectedText))

            val emptyParsed = parse("~$tag:~")
            assertEquals("空标签 ~$tag:~ 应保留原样", "~$tag:~", emptyParsed.text)
            assertTrue("空标签 ~$tag:~ 不应产生 span", emptyParsed.spanStyles.isEmpty())

            val unclosedParsed = parse("~$tag:val")
            assertEquals("未闭合标签 ~$tag:val 应保留原样", "~$tag:val", unclosedParsed.text)
            assertTrue("未闭合标签 ~$tag:val 不应产生 span", unclosedParsed.spanStyles.isEmpty())
        }
    }

    @Test
    fun `cite tag requires close marker and allows empty body`() {
        val expectedStyle = SpanStyle(fontStyle = FontStyle.Italic, color = baseColor.copy(alpha = 0.85f))
        assertEquals(expectedStyle, styleOf(parse("~cite:book~"), "book"))

        val emptyCite = parse("a ~cite:~ b")
        assertEquals("a  b", emptyCite.text)
        assertEquals(1, emptyCite.spanStyles.size)
        assertEquals(expectedStyle, emptyCite.spanStyles.single().item)

        val unclosedCite = parse("~cite:book")
        assertEquals("~cite:book", unclosedCite.text)
        assertTrue(unclosedCite.spanStyles.isEmpty())
    }

    @Test
    fun `all open-ended tilde tags handle closed, unclosed, and empty forms`() {
        val expectedOpen = listOf(
            "df" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF6A1B9A)),
            "sm" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00695C)),
            "gf" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFE65100)),
            "vc" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF1565C0)),
            "vd" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFAD1457)),
            "wp" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF00897B)),
            "fs" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF5D4037)),
            "ur" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFC62828)),
            "rg" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF6A1B9A)),
            "sd" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF0277BD)),
            "pv" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF546E7A)),
            "ph" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32)),
            "tk" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFFEF6C00)),
            "qd" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF37474F)),
            "oa" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00695C)),
            "cl" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF00838F)),
            "hz" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF6A1B9A)),
            "an" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF283593)),
            "nv" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00838F)),
            "sh" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFC62828)),
            "cp" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF6A1B9A)),
            "ex" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFAD1457)),
            "lw" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFFB71C1C)),
            "fw" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF1565C0)),
            "ce" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32)),
            "vf" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFF4A148C)),
            "ss" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF00695C)),
            "pq" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF283593)),
            "cr" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFF37474F)),
            "mk" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF5D4037)),
            "ft" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00695C)),
            "sr" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF4527A0)),
            "ll" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF0277BD)),
            "pm" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF546E7A)),
            "uf" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFFBF360C)),
            "rx" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF6A1B9A)),
            "st" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFFF9A825)),
            "mf" to SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFF37474F)),
            "tp" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00838F)),
            "rr" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFFAD1457)),
            "ps" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF6A1B9A)),
            "ls" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF5D4037)),
            "rc" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF455A64)),
            "az" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF3949AB)),
            "ga" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF00838F)),
            "sg" to SpanStyle(fontWeight = FontWeight.SemiBold, color = Color(0xFF00897B)),
            "tx" to SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFF5E35B1)),
        )
        assertEquals(47, expectedOpen.size)
        assertEquals(74, INLINE_TAG_SPECS.size)
        expectedOpen.forEach { (tag, expectedStyle) ->
            val closed = parse("~$tag:ok~ tail")
            assertEquals("ok tail", closed.text)
            assertEquals(expectedStyle, closed.spanStyles.single().item)
            assertEquals(0, closed.spanStyles.single().start)
            assertEquals(2, closed.spanStyles.single().end)

            val unclosed = parse("pre ~$tag:eof")
            assertEquals("pre eof", unclosed.text)
            assertEquals(expectedStyle, unclosed.spanStyles.single().item)
            assertEquals(4, unclosed.spanStyles.single().start)
            assertEquals(7, unclosed.spanStyles.single().end)

            val empty = parse("a ~$tag:~ b")
            assertEquals("a  b", empty.text)
            assertEquals(1, empty.spanStyles.size)
        }
    }

    @Test
    fun `unknown and malformed tilde tokens stay literal`() {
        listOf("~unknown:x~", "~PIN:x~", "~abcdef:x~", "~", "~:", "~a:~").forEach { input ->
            val parsed = parse(input)
            assertEquals(input, parsed.text)
            assertTrue("不应匹配未知标签: $input", parsed.spanStyles.isEmpty())
        }
    }

    @Test
    fun `markdown links attach clickable annotation and medium underline style`() {
        val clicked = mutableListOf<String>()
        val parsed = parse("参见 [官网](https://example.com/docs?a=1)", onLinkClick = { clicked += it })
        assertEquals("参见 官网", parsed.text)
        val linkRange = parsed.getLinkAnnotations(0, parsed.length).single()
        assertEquals(3, linkRange.start)
        assertEquals(5, linkRange.end)
        val clickable = linkRange.item as LinkAnnotation.Clickable
        assertEquals("https://example.com/docs?a=1", clickable.tag)
        clickable.linkInteractionListener?.onClick(clickable)
        assertEquals(listOf("https://example.com/docs?a=1"), clicked)

        assertEquals(
            SpanStyle(
                color = customLinkColor,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium,
            ),
            parsed.spanStyles.single().item,
        )

        assertEquals("[label](https://example.com", parse("[label](https://example.com").text)
        assertEquals("[label]", parse("[label]").text)
    }

    @Test
    fun `bare urls strip trailing punctuation, respect stop chars, and omit medium weight`() {
        val clicked = mutableListOf<String>()
        listOf(".", ",", ";", ":", "!", "?", ")", "]", "}").forEach { punctuation ->
            val parsed = parse("go https://a.com/p$punctuation end", onLinkClick = { clicked += it })
            assertEquals("go https://a.com/p$punctuation end", parsed.text)
            val linkRange = parsed.getLinkAnnotations(0, parsed.length).single()
            assertEquals("https://a.com/p", parsed.text.substring(linkRange.start, linkRange.end))
            val clickable = linkRange.item as LinkAnnotation.Clickable
            clickable.linkInteractionListener?.onClick(clickable)
            assertEquals(
                SpanStyle(color = customLinkColor, textDecoration = TextDecoration.Underline),
                parsed.spanStyles.single().item,
            )
        }
        assertEquals(9, clicked.size)
        assertTrue(clicked.all { it == "https://a.com/p" })

        listOf("<", ">", "\"", "'").forEach { stop ->
            val parsed = parse("go http://b.com${stop}tail")
            val linkRange = parsed.getLinkAnnotations(0, parsed.length).single()
            assertEquals("http://b.com", parsed.text.substring(linkRange.start, linkRange.end))
        }

        val degenerate = parse("x http://. y")
        val degenerateLink = degenerate.getLinkAnnotations(0, degenerate.length).single()
        assertEquals("http://", degenerate.text.substring(degenerateLink.start, degenerateLink.end))
    }

    @Test
    fun `mixed inline content coalesces plain runs and preserves default link color`() {
        val parsed = inlineMarkdown(
            text = "你好 **世界** ~at:小王~ [链接](https://x.test) 和 http://y.test! 🚀",
            baseColor = baseColor,
        )
        assertEquals("你好 世界 @小王 链接 和 http://y.test! 🚀", parsed.text)
        val links = parsed.getLinkAnnotations(0, parsed.length)
        assertEquals(2, links.size)
        assertEquals("https://x.test", (links[0].item as LinkAnnotation.Clickable).tag)
        assertEquals("http://y.test", (links[1].item as LinkAnnotation.Clickable).tag)
        assertEquals(DefaultMarkdownLinkColor, parsed.spanStyles[2].item.color)
        assertEquals(DefaultMarkdownLinkColor, parsed.spanStyles[3].item.color)
    }
}
