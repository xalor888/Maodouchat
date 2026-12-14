package com.maodouchat.domain.messaging

import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 时间约定解析只认能确定的口径：歧义（「明天3点」没说上午下午）宁可返回 null，
 * 由界面原样展示，绝不猜一个可能错的时间点。
 */
class AgentTimeExpressionParserTest {

    // 2026-12-08 是周二。
    private val reference = LocalDateTime.of(2026, 12, 8, 10, 0)

    private fun parse(text: String) = AgentTimeExpressionParser.parse(text, reference)

    @Test
    fun `afternoon hour with day offset resolves to concrete time`() {
        val resolved = parse("明天下午3点")

        assertEquals(LocalDateTime.of(2026, 12, 9, 15, 0), resolved?.dateTime)
        assertTrue(resolved!!.hasTime)
        assertFalse(resolved.deadlineOnly)
    }

    @Test
    fun `twenty four hour clock resolves without period words`() {
        val resolved = parse("明天15:00")

        assertEquals(LocalDateTime.of(2026, 12, 9, 15, 0), resolved?.dateTime)
        assertTrue(resolved!!.hasTime)
    }

    @Test
    fun `ambiguous bare three oclock is not guessed`() {
        assertNull(parse("明天3点"))
        assertNull(parse("3点半"))
    }

    @Test
    fun `weekday deadline keeps the deadline flag`() {
        val resolved = parse("周五前")

        assertEquals(LocalDateTime.of(2026, 12, 11, 0, 0), resolved?.dateTime)
        assertFalse(resolved!!.hasTime)
        assertTrue(resolved.deadlineOnly)
    }

    @Test
    fun `next week monday morning resolves`() {
        val resolved = parse("下周一上午9点")

        assertEquals(LocalDateTime.of(2026, 12, 14, 9, 0), resolved?.dateTime)
        assertTrue(resolved!!.hasTime)
    }

    @Test
    fun `explicit month and day resolves to a date only item`() {
        val resolved = parse("12月31日")

        assertEquals(LocalDateTime.of(2026, 12, 31, 0, 0), resolved?.dateTime)
        assertFalse(resolved!!.hasTime)
    }

    @Test
    fun `tonight stays today when the hour is still ahead`() {
        val resolved = parse("晚上8点")

        assertEquals(LocalDateTime.of(2026, 12, 8, 20, 0), resolved?.dateTime)
    }

    @Test
    fun `morning hour already passed rolls to tomorrow`() {
        val resolved = parse("早上8点")

        assertEquals(LocalDateTime.of(2026, 12, 9, 8, 0), resolved?.dateTime)
    }

    @Test
    fun `day only rolls to next month when already passed`() {
        val resolved = parse("3号")

        assertEquals(LocalDateTime.of(2027, 1, 3, 0, 0), resolved?.dateTime)
        assertFalse(resolved!!.hasTime)
    }

    @Test
    fun `explicit next month does not get mistaken for this month`() {
        val resolved = parse("下个月5号")

        assertEquals(LocalDateTime.of(2027, 1, 5, 0, 0), resolved?.dateTime)
    }

    @Test
    fun `half past noon with period marker resolves`() {
        val resolved = parse("明天中午12点半")

        assertEquals(LocalDateTime.of(2026, 12, 9, 12, 30), resolved?.dateTime)
    }

    @Test
    fun `plain weekday with an already passed hour moves a week ahead`() {
        val fridayAfternoon = LocalDateTime.of(2026, 12, 11, 15, 0)

        val resolved = AgentTimeExpressionParser.parse("周五上午9点", fridayAfternoon)

        assertEquals(LocalDateTime.of(2026, 12, 18, 9, 0), resolved?.dateTime)
    }

    @Test
    fun `unsupported phrase stays unresolved`() {
        assertNull(parse("有空再说"))
        assertNull(parse("尽快"))
        assertNull(parse("25点"))
    }

    @Test
    fun `format shows date and time or the deadline marker`() {
        assertEquals("12-09 15:00", AgentTimeExpressionParser.format(parse("明天下午3点")!!))
        assertEquals("12-11 前", AgentTimeExpressionParser.format(parse("周五前")!!))
        assertEquals("12-31", AgentTimeExpressionParser.format(parse("12月31日")!!))
    }
}
