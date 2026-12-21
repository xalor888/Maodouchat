package com.maodouchat.domain.messaging

import java.time.Instant
import java.time.ZoneId

/**
 * AI 建任务时把 dueText 解析成提醒用的 epoch millis。
 *
 * 解析口径完全复用 [AgentTimeExpressionParser]（相对日 / 周几 / 月日 / 24 小时制 / 「前」截止），
 * 参考时刻与 [AgentInboxExtractPolicy.assemble] 一致：调用当下 + 系统默认时区。
 * 空串、纯空白、「无」以及解析不出的说法一律返回 null，由调用方保留原文 dueText。
 */
object AgentTaskDueResolution {

    fun resolve(
        dueText: String?,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val raw = dueText?.takeIf { it.isNotBlank() } ?: return null
        val reference = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDateTime()
        val resolved = AgentTimeExpressionParser.parse(raw, reference) ?: return null
        return resolved.dateTime.atZone(zoneId).toInstant().toEpochMilli()
    }
}
