// Fuzz / random-oracle tests for StableIds (checklist line 931, 220th block).
// Test-only, zero production changes. Oracle is the probed Kotlin
// whitespace set, hand-written, never calls Char.isWhitespace / String.isBlank().
package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// Kotlin 的 Char.isWhitespace（stdlib 2.4.0 实测，全 BMP 扫过，见 #217）：
// 控制符 \t \n \u000B \f \r \u001C..\u001F，加 Unicode 空格类 Zs/Zl/Zp 全集。
// 跟 Java Character.isWhitespace 是反的：\u00A0/\u2007/\u202F 算空白，\u0085 不算。
private val BLANK_UNITS_220 = setOf(
    0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
    0xA0, 0x1680,
    0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
    0x2008, 0x2009, 0x200A,
    0x2028, 0x2029, 0x202F, 0x205F, 0x3000
)

private fun isBlank220(s: String): Boolean = s.all { it.code in BLANK_UNITS_220 }

private val WS_CHARS_220 = charArrayOf(
    '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', '\u001C', '\u001D',
    '\u001E', '\u001F', ' ', '\u00A0', '\u1680', '\u2000', '\u2001', '\u2002',
    '\u2003', '\u2004', '\u2005', '\u2006', '\u2007', '\u2008', '\u2009',
    '\u200A', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000'
)

private val TEXT_RANGES_220 = arrayOf(
    0x20 to 0x7E,
    0x00A0 to 0x00FF, 0x0100 to 0x017F, 0x0370 to 0x03FF, 0x0400 to 0x04FF,
    0x2000 to 0x206F, 0x3000 to 0x30FF, 0x4E00 to 0x4FFF, 0xFF00 to 0xFFEF,
    0x10000 to 0x1FFFF, 0x20000 to 0x2A6DF
)

private fun randomString220(r: Random): String {
    val sb = StringBuilder()
    repeat(r.nextInt(0, 13)) {
        when (r.nextInt(10)) {
            0 -> sb.append(WS_CHARS_220[r.nextInt(WS_CHARS_220.size)])
            1 -> sb.append(r.nextInt(0x00, 0x20).toChar())
            2 -> sb.append(r.nextInt(0xD800, 0xE000).toChar())
            else -> {
                val (lo, hi) = TEXT_RANGES_220[r.nextInt(TEXT_RANGES_220.size)]
                sb.appendCodePoint(r.nextInt(lo, hi + 1))
            }
        }
    }
    return sb.toString()
}

private fun assertRejects220(block: () -> Unit) {
    assertFailsWith<IllegalArgumentException> { block() }
}

// ---------- tests ----------

class StableIdsFuzzTest {

    @Test
    fun randomStringsAcceptOrReject() {
        val r = Random(220301)
        repeat(300) {
            val s = randomString220(r)
            if (isBlank220(s)) {
                assertRejects220 { AccountId(s) }
                assertRejects220 { ConversationId(s) }
                assertRejects220 { MessageId(s) }
            } else {
                assertEquals(s, AccountId(s).value)
                assertEquals(s, ConversationId(s).value)
                assertEquals(s, MessageId(s).value)
            }
        }
    }

    @Test
    fun pinnedWhitespaceEdges() {
        for (unit in WS_CHARS_220) {
            val s = unit.toString()
            assertTrue(isBlank220(s))
            assertRejects220 { AccountId(s) }
            assertRejects220 { ConversationId(s) }
            assertRejects220 { MessageId(s) }
        }
        // \u0085 是 Java 空白、不是 Kotlin 空白：单字符成 ID 必须放行。
        assertFalse(isBlank220("\u0085"))
        assertEquals("\u0085", AccountId("\u0085").value)
        // 其余控制符也不是 Kotlin 空白。
        for (unit in listOf('\u0000', '\u001B', '\u007F')) {
            assertFalse(isBlank220(unit.toString()))
            assertEquals(unit.toString(), MessageId(unit.toString()).value)
        }
        assertTrue(isBlank220(""))
        assertRejects220 { AccountId("") }
        assertTrue(isBlank220("\u00A0\u2007\u202F"))
        assertRejects220 { ConversationId("\u00A0\u2007\u202F") }
        assertFalse(isBlank220("a\u00A0"))
        assertFalse(isBlank220("\u00A0a"))
        assertFalse(isBlank220("a b"))
        assertEquals("a\u00A0", AccountId("a\u00A0").value)
        assertEquals(" u1 ", ConversationId(" u1 ").value)
    }

    @Test
    fun valueSemantics() {
        assertEquals(MessageId("m1"), MessageId("m1"))
        assertFalse(MessageId("m1") == MessageId("m2"))
        assertEquals("m1".hashCode(), MessageId("m1").hashCode())
        // @JvmInline value class 的 toString 是 ClassName(value=…) 形式，不是原值（Kotlin 2.4.0 实测）。
        assertEquals("AccountId(value=u1)", AccountId("u1").toString())
        assertEquals("ConversationId(value=c-42)", ConversationId("c-42").toString())
        assertEquals("MessageId(value=m1)", MessageId("m1").toString())
        assertEquals("c-42", ConversationId("c-42").value)
    }
}
