package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.Message
import com.maodouchat.ui.component.BubbleGroupPosition
import java.util.Calendar
import kotlin.math.abs

/**
 * 同一发送者、2 分钟内、同一天的消息连成一组。
 *
 * 与 `:domain:conversation` 的 6 分钟分组策略分开：domain 的 `ChatItem.isGroupEdge`
 * 仍供其它列表使用，这里只覆盖聊天详情气泡的视觉分组，属于纯 UI 口径。
 * 回复消息本身会开启新组（避免引用块贴着上一条气泡），下一条回复也会结束当前组。
 */
internal object BubbleGroupingPolicy {
    /** 2 分钟：主人指定的连发窗口。 */
    const val GROUP_WINDOW_MS: Long = 2L * 60L * 1000L

    fun position(
        message: Message,
        previous: Message?,
        next: Message?,
    ): BubbleGroupPosition {
        val isFirst = previous == null || !joinsGroup(previous, message)
        val isLast = next == null || !joinsGroup(message, next)
        return BubbleGroupPosition(isFirstInGroup = isFirst, isLastInGroup = isLast)
    }

    private fun joinsGroup(first: Message, second: Message): Boolean {
        if (first.senderId != second.senderId) return false
        if (!sameDay(first.timestamp, second.timestamp)) return false
        if (abs(second.timestamp - first.timestamp) >= GROUP_WINDOW_MS) return false
        // 回复消息自带引用块，必须从新组开始；同时让上一条成为组尾。
        if (second.parsedMeta().replyToId != null) return false
        return true
    }

    private fun sameDay(first: Long, second: Long): Boolean {
        val firstCalendar = Calendar.getInstance().apply { timeInMillis = first }
        val secondCalendar = Calendar.getInstance().apply { timeInMillis = second }
        return firstCalendar.get(Calendar.YEAR) == secondCalendar.get(Calendar.YEAR) &&
            firstCalendar.get(Calendar.DAY_OF_YEAR) == secondCalendar.get(Calendar.DAY_OF_YEAR)
    }
}
