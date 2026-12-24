package com.maodouchat.server.plugins

import io.ktor.http.Parameters
import io.ktor.http.parametersOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 群玩法 limit 的**源头钳制**。
 *
 * 背景：早期 `parseGroupPlayLimit` 不钳制，靠签到榜/接龙/PK/投票同步四个下游仓储各自
 * `.limit(limit.coerceIn(1, 100))` 兜住 —— 兜是兜住了，但那是"每个消费方都必须记得"的约定。
 * 本用例钉住新的约定：**源头就把 limit 收进 1..100**，下游忘了也不会吃 `?limit=1000000`。
 *
 * 注意这与四个下游的行为**完全一致**（它们钳的也是 1..100），所以不是行为变更，
 * 而是把同一约束前移；断言里同时覆盖四条边界：非法值、负数、超上限、缺省。
 */
class GroupPlayLimitParseTest {

    private fun params(query: String): Parameters =
        if (query.isBlank()) Parameters.Empty else parametersOf(*query.split("&").map {
            val (k, v) = it.split("=", limit = 2)
            k to listOf(v)
        }.toTypedArray())

    @Test
    fun `missing or unparsable limit falls back to the default`() {
        assertEquals(30, parseGroupPlayLimit(params("")))
        assertEquals(20, parseGroupPlayLimit(params(""), defaultLimit = 20))
        assertEquals(30, parseGroupPlayLimit(params("limit=abc")))
    }

    @Test
    fun `out-of-range limit is clamped at the source`() {
        assertEquals(100, parseGroupPlayLimit(params("limit=1000000")), "超大 limit 必须在源头夹到上限")
        assertEquals(1, parseGroupPlayLimit(params("limit=0")), "0 必须夹到下限")
        assertEquals(1, parseGroupPlayLimit(params("limit=-5")), "负数必须夹到下限")
    }

    @Test
    fun `in-range limit is passed through unchanged`() {
        assertEquals(7, parseGroupPlayLimit(params("limit=7")))
        assertEquals(100, parseGroupPlayLimit(params("limit=100")))
    }
}
