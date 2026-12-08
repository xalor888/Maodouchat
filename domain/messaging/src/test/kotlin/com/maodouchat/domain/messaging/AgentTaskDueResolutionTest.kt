package com.maodouchat.domain.messaging

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AgentTaskDueResolutionTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val reference: LocalDateTime = LocalDateTime.of(2026, 12, 8, 9, 30)
    private val nowMillis: Long = reference.atZone(zone).toInstant().toEpochMilli()

    private fun resolve(text: String?) = AgentTaskDueResolution.resolve(text, nowMillis, zone)

    @Test
    fun `relative day with explicit period resolves to that instant`() {
        val expected = LocalDateTime.of(2026, 12, 9, 15, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, resolve("明天下午3点"))
    }

    @Test
    fun `weekday deadline resolves to the deadline day`() {
        // 2026-12-08 是周二，周五 = 12-11。
        val expected = LocalDateTime.of(2026, 12, 11, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, resolve("周五前"))
    }

    @Test
    fun `month day resolves within the same year`() {
        val expected = LocalDateTime.of(2026, 12, 31, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, resolve("12月31日"))
    }

    @Test
    fun `blank none and unparseable text stay unresolved`() {
        listOf(null, "", "   ", "\t\n", "无", "没有", "none", "null", "-", "—", "看情况", "明天3点")
            .forEach { text -> assertNull(resolve(text), "不应解析出 dueAt: $text") }
    }

    @Test
    fun `resolved instant matches the parser output for the same reference`() {
        val parsed = assertNotNull(
            AgentTimeExpressionParser.parse("明天下午3点", reference)
        )
        assertEquals(
            parsed.dateTime.atZone(zone).toInstant().toEpochMilli(),
            resolve("明天下午3点"),
        )
    }

    @Test
    fun `system default zone is used when none is passed`() {
        val systemZone = ZoneId.systemDefault()
        val systemReference = java.time.Instant.ofEpochMilli(nowMillis).atZone(systemZone).toLocalDateTime()
        val expected = assertNotNull(AgentTimeExpressionParser.parse("明天下午3点", systemReference))
            .dateTime
            .atZone(systemZone)
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, AgentTaskDueResolution.resolve("明天下午3点", nowMillis))
    }
}
