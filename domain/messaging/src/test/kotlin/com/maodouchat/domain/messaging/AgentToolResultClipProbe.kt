package com.maodouchat.domain.messaging

import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 独立于生产实现的截断契约探针，供 fuzz 用例复用：
 * 短文本原样返回；超长文本不超过上限、开头有公告、正文是原文的严格前缀、
 * 切点不落在代理对中间。
 */
internal fun assertClipContract(original: String, limit: Int, actual: String) {
    if (original.length <= limit) {
        assertEquals(original, actual, "text at or under $limit must pass through")
        return
    }
    assertTrue(actual.length <= limit, "clipped length ${actual.length} exceeds $limit")
    assertTrue(
        actual.startsWith(AgentToolResultClip.TRUNCATION_PREFIX),
        "truncated output must open with the notice"
    )
    val noticeEnd = actual.indexOf('\n')
    assertTrue(noticeEnd > 0, "notice line must end with a newline")
    assertTrue(
        actual.substring(0, noticeEnd).contains(original.length.toString()),
        "notice must state the original length"
    )
    val payload = actual.substring(noticeEnd + 1)
    assertTrue(payload.length < original.length, "payload must actually be cut")
    assertTrue(original.startsWith(payload), "payload must be an exact prefix of the original")
    if (payload.isNotEmpty()) {
        assertTrue(
            !Character.isHighSurrogate(payload.last()),
            "cut must not split a surrogate pair"
        )
    }
}
