package com.maodouchat.domain.messaging

// 勿扰窗口钳制：分钟 0~1439、小时 0~23（逐字平移自设置通知簇）。
object DndWindowPolicy {
    const val MINUTE_OF_DAY_MAX = 1439
    const val HOUR_OF_DAY_MAX = 23

    fun clampMinuteOfDay(minute: Int): Int = minute.coerceIn(0, MINUTE_OF_DAY_MAX)
    fun clampHourOfDay(hour: Int): Int = hour.coerceIn(0, HOUR_OF_DAY_MAX)
    fun clampWindow(startMinute: Int, endMinute: Int): Pair<Int, Int> =
        clampMinuteOfDay(startMinute) to clampMinuteOfDay(endMinute)

    /**
     * 起止落在同一分钟时窗口为空，抑制策略会把「已启用」当成永不触发。
     * 设置页必须拒绝这种保存，避免开关显示已开但实际无效。
     */
    fun isEmptyWindow(startMinute: Int, endMinute: Int): Boolean =
        clampMinuteOfDay(startMinute) == clampMinuteOfDay(endMinute)
}
