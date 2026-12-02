package com.maodouchat.domain.groups

/**
 * 每群成员上限的纯策略：与服务端 `[2, 全局 max_group_size]` 契约保持一致，
 * 同时给 UI 一个可单测的解析/边界判断入口。
 */
object GroupMemberLimitPolicy {
    const val MIN = 2
    const val HARD_MAX = 500

    enum class Error { EMPTY, NOT_A_NUMBER, OUT_OF_RANGE }

    data class Parsed(val limit: Int?, val error: Error?)

    fun upperBound(globalLimit: Int): Int = globalLimit.coerceIn(MIN, HARD_MAX)

    fun effective(groupLimit: Int?, globalLimit: Int): Int = groupLimit ?: upperBound(globalLimit)

    fun isWithinRange(value: Int, globalLimit: Int): Boolean =
        value in MIN..upperBound(globalLimit)

    fun parse(raw: String, globalLimit: Int): Parsed {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Parsed(null, Error.EMPTY)
        val value = trimmed.toIntOrNull() ?: return Parsed(null, Error.NOT_A_NUMBER)
        if (!isWithinRange(value, globalLimit)) return Parsed(null, Error.OUT_OF_RANGE)
        return Parsed(value, null)
    }
}
