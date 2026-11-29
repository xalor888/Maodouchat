package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

private const val HEX223 = "0123456789ABCDEF"

private fun encodeOracle223(raw: String): String = buildString {
    for (ch in raw) {
        if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
            append(ch)
        } else {
            for (b in ch.toString().toByteArray(Charsets.UTF_8)) {
                append('%')
                append(HEX223[(b.toInt() shr 4) and 0xF])
                append(HEX223[b.toInt() and 0xF])
            }
        }
    }
}

// 生产侧是大写后查表；这里直接按字符取值，两者对全部字符等价。
private fun hexValue223(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> -1
}

private fun decodeOracle223(raw: String): String = buildString {
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '%' && i + 2 < raw.length) {
            val hi = hexValue223(raw[i + 1])
            val lo = hexValue223(raw[i + 2])
            if (hi >= 0 && lo >= 0) {
                append(((hi shl 4) or lo).toChar())
                i += 3
                continue
            }
        }
        append(if (c == '+') ' ' else c)
        i++
    }
}

// ---------- generators ----------

private val ENCODE_FRAGMENTS223 = listOf(
    "", "a", "Z", "0", "9", "-", "_", ".", "~", " ", "%", "+", "/", "?", "=", "&", "#",
    ":", ";", "@", "[", "]", "!", "$", "'", "(", ")", "*", ",", "\"", "<", ">", "\\", "^",
    "{", "}", "|", "é", "ü", "ß", "你", "好", "\u00A0", "\u0085", "\t", "\n", "\u0001",
    "\u007F", "\uD83D\uDE00", "hello", "chat-1", "m_42", "a b", "100%",
)

private fun randomEncodeInput223(r: Random): String {
    val parts = r.nextInt(1, 4)
    return buildString {
        repeat(parts) { append(ENCODE_FRAGMENTS223[r.nextInt(ENCODE_FRAGMENTS223.size)]) }
    }
}

private val DECODE_FRAGMENTS223 = listOf(
    "", "a", "Z", "%", "%4", "%41", "%4a", "%4A", "%2F", "%25", "%2B", "%20", "%00",
    "%C3%A9", "%c3%a9", "%GG", "%4G", "%G4", "+", " ", "%41%42", "a+b", "x%4", "ab%41",
    "%414", "%%41", "%E4%BD%A0", "100%25", "%ff", "%FF", "%0a", "%0A", "%3f", "%3D",
)

private fun randomDecodeInput223(r: Random): String {
    val parts = r.nextInt(1, 4)
    return buildString {
        repeat(parts) { append(DECODE_FRAGMENTS223[r.nextInt(DECODE_FRAGMENTS223.size)]) }
    }
}

// ---------- tests ----------

class AppLinkEncodingFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(223101)
        repeat(300) {
            val input = randomEncodeInput223(r)
            assertEquals(encodeOracle223(input), AppLinkRouter.encodePathSegment(input))
            val encoded = randomDecodeInput223(r)
            assertEquals(decodeOracle223(encoded), AppLinkRouter.decodeComponent(encoded))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(223102)
        repeat(200) {
            val input = ENCODE_FRAGMENTS223[r.nextInt(ENCODE_FRAGMENTS223.size)]
            assertEquals(encodeOracle223(input), AppLinkRouter.encodePathSegment(input))
            val encoded = DECODE_FRAGMENTS223[r.nextInt(DECODE_FRAGMENTS223.size)]
            assertEquals(decodeOracle223(encoded), AppLinkRouter.decodeComponent(encoded))
        }
        // % 末尾判定：i + 2 < length 才解码，刚好两位 hex 在尾部能解、只剩一位不解。
        assertEquals("A", AppLinkRouter.decodeComponent("%41"))
        assertEquals("abA", AppLinkRouter.decodeComponent("ab%41"))
        assertEquals("x%4", AppLinkRouter.decodeComponent("x%4"))
        assertEquals("%4", AppLinkRouter.decodeComponent("%4"))
        assertEquals("A4", AppLinkRouter.decodeComponent("%414"))
        assertEquals("%A", AppLinkRouter.decodeComponent("%%41"))
    }

    @Test
    fun pinnedCases() {
        // 未保留字符原样通过。
        assertEquals("AZaz09-_.~", AppLinkRouter.encodePathSegment("AZaz09-_.~"))
        // 保留字符逐字节大写十六进制。
        assertEquals("%20", AppLinkRouter.encodePathSegment(" "))
        assertEquals("%2F", AppLinkRouter.encodePathSegment("/"))
        assertEquals("%25", AppLinkRouter.encodePathSegment("%"))
        assertEquals("%2B", AppLinkRouter.encodePathSegment("+"))
        assertEquals("%3F", AppLinkRouter.encodePathSegment("?"))
        assertEquals("%3D", AppLinkRouter.encodePathSegment("="))
        assertEquals("%26", AppLinkRouter.encodePathSegment("&"))
        assertEquals("%23", AppLinkRouter.encodePathSegment("#"))
        // 字母原样通过：é/你/ü/ß 都是字母；非字母的多字节字符才按 UTF-8 编码。
        assertEquals("é", AppLinkRouter.encodePathSegment("é"))
        assertEquals("你", AppLinkRouter.encodePathSegment("你"))
        assertEquals("ü", AppLinkRouter.encodePathSegment("ü"))
        assertEquals("ß", AppLinkRouter.encodePathSegment("ß"))
        assertEquals("%C2%A0", AppLinkRouter.encodePathSegment("\u00A0"))
        assertEquals("%C2%85", AppLinkRouter.encodePathSegment("\u0085"))
        assertEquals("%01", AppLinkRouter.encodePathSegment("\u0001"))
        assertEquals("%7F", AppLinkRouter.encodePathSegment("\u007F"))
        // 逐字符编码：孤立代理项的 UTF-8 字节是单个 '?'（0x3F），不是 U+FFFD（JDK 17 实测）。
        assertEquals("%3F%3F", AppLinkRouter.encodePathSegment("\uD83D\uDE00"))
        // 解码只认两位十六进制，大小写都认；%XX 还原的是单字节字符，不是 UTF-8。
        assertEquals("J", AppLinkRouter.decodeComponent("%4a"))
        assertEquals("J", AppLinkRouter.decodeComponent("%4A"))
        assertEquals("/", AppLinkRouter.decodeComponent("%2F"))
        assertEquals("%", AppLinkRouter.decodeComponent("%25"))
        assertEquals(" ", AppLinkRouter.decodeComponent("+"))
        assertEquals("\u00C3\u00A9", AppLinkRouter.decodeComponent("%C3%A9"))
        assertEquals(2, AppLinkRouter.decodeComponent("%C3%A9").length)
        assertEquals("\u0000", AppLinkRouter.decodeComponent("%00"))
        // 非法转义原样保留：坏 hex 不吃掉后面的字符。
        assertEquals("%GG", AppLinkRouter.decodeComponent("%GG"))
        assertEquals("%4G", AppLinkRouter.decodeComponent("%4G"))
        assertEquals("%G4", AppLinkRouter.decodeComponent("%G4"))
        assertEquals("AB", AppLinkRouter.decodeComponent("%41%42"))
        assertEquals("a b", AppLinkRouter.decodeComponent("a+b"))
    }

    @Test
    fun roundTripCases() {
        val r = Random(223103)
        // ASCII 往返恒等：编码只转义非保留字符，解码逐字节还原。
        val ascii = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~ %+/=?&#:;@[]!$'()*,\",<>\\^`{|}"
        repeat(200) {
            val input = buildString {
                repeat(r.nextInt(1, 8)) { append(ascii[r.nextInt(ascii.length)]) }
            }
            assertEquals(input, AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment(input)))
        }
        // 编码结果只含未保留字符与 %XX。
        repeat(200) {
            val input = randomEncodeInput223(r)
            val encoded = AppLinkRouter.encodePathSegment(input)
            assertTrue(encoded.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' || it == '~' || it == '%' })
            assertFalse(encoded.contains(' '))
        }
        // 字母往返恒等；非字母多字节字符不往返：编码是 UTF-8 字节，解码是单字节字符。
        assertEquals("é", AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment("é")))
        assertEquals("你", AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment("你")))
        assertEquals("\u00C2\u00A0", AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment("\u00A0")))
        assertFalse(AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment("\u00A0")) == "\u00A0")
        assertEquals("??", AppLinkRouter.decodeComponent(AppLinkRouter.encodePathSegment("\uD83D\uDE00")))
    }
}
