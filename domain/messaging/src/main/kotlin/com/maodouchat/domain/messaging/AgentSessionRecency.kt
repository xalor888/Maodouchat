package com.maodouchat.domain.messaging

/**
 * 会话列表的时间标签分档。
 *
 * `DateUtils` 在 1 分钟内会给出「0 minutes ago」/「in 0 minutes」这种不自然的文案，
 * 列表对一分钟内的更新改用本地化的「刚刚」。
 */
object AgentSessionRecency {

    const val JUST_NOW_WINDOW_MS: Long = 60_000L

    fun isJustNow(timestamp: Long, now: Long): Boolean =
        timestamp > 0L && now - timestamp < JUST_NOW_WINDOW_MS
}
