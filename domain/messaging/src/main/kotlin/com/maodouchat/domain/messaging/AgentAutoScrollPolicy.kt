package com.maodouchat.domain.messaging

/**
 * 流式输出时是否把列表跟到底。
 *
 * 之前每个 token 到达都无条件 `animateScrollToItem(last)`：用户向上翻看长回复时，
 * 列表会不停被拽回底部，等于无法阅读。这里把判据提出来：
 * 只有「用户本来就在底部附近」且「没有主动暂停」时才继续跟随。
 */
object AgentAutoScrollPolicy {

    /** 距离末尾还剩几条仍算「在底部」。留 1 条余量，避免可视区边缘的抖动。 */
    const val BOTTOM_TOLERANCE: Int = 1

    fun shouldFollow(lastVisibleIndex: Int, totalItems: Int, userScrollPaused: Boolean): Boolean {
        if (totalItems <= 0) return false
        if (userScrollPaused) return false
        return lastVisibleIndex >= totalItems - 1 - BOTTOM_TOLERANCE
    }
}
