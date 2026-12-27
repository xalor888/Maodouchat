package com.maodouchat.domain.messaging

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 一条解析成功的时间约定；[hasTime] 为 false 时 [dateTime] 落在当天 00:00。 */
data class AgentResolvedTime(
    val dateTime: LocalDateTime,
    val hasTime: Boolean,
    val deadlineOnly: Boolean,
)

/**
 * 从中文时间说法里解析具体时间点，只覆盖能确定的口径。
 *
 * 刻意不做的事：没有「上午/下午」的 1~6 点（「明天3点」）不猜；
 * 只认常见的相对日、周几、月日与 24 小时制。解析不出就返回 null，
 * 由界面原样展示原文。
 */
object AgentTimeExpressionParser {

    private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val dateFormatter = DateTimeFormatter.ofPattern("MM-dd")
    private val noneWords = setOf("无", "没有", "none", "null", "-", "—")

    fun parse(expression: String, reference: LocalDateTime): AgentResolvedTime? {
        var text = normalize(expression)
        if (text.isBlank() || text in noneWords) return null

        var deadlineOnly = false
        for (suffix in listOf("之前", "以前", "前")) {
            if (text.endsWith(suffix)) {
                text = text.removeSuffix(suffix)
                deadlineOnly = true
                break
            }
        }
        if (text.startsWith("截止")) {
            text = text.removePrefix("截止")
            deadlineOnly = true
        }

        var dayOffset: Long? = null
        for ((word, offset) in RELATIVE_DAYS) {
            if (text.contains(word)) {
                dayOffset = offset
                text = text.replace(word, "")
                break
            }
        }

        var date: LocalDate? = null
        var explicitWeekday = false
        var monthScope: Int? = null
        MONTH_SCOPE_REGEX.find(text)?.let { match ->
            monthScope = when (match.groupValues[1]) {
                "下个", "下" -> 1
                else -> 0
            }
            text = text.replace(match.value, "")
        }

        WEEKDAY_REGEX.find(text)?.let { match ->
            val target = weekdayValue(match.groupValues[2]) ?: return null
            val mode = match.groupValues[1]
            val today = reference.toLocalDate()
            val fromMonday = target - today.dayOfWeek.value
            val days = when (mode) {
                "下" -> 7 - today.dayOfWeek.value + target
                "本", "这" -> if (fromMonday < 0) fromMonday + 7 else fromMonday
                else -> ((fromMonday % 7) + 7) % 7
            }
            date = today.plusDays(days.toLong())
            explicitWeekday = true
            text = text.replace(match.value, "")
        }

        if (date == null) {
            MONTH_DAY_REGEX.find(text)?.let { match ->
                val month = match.groupValues[1].toIntOrNull() ?: return null
                val day = match.groupValues[2].toIntOrNull() ?: return null
                val candidate = safeDate(reference.year, month, day) ?: return null
                date = if (candidate < reference.toLocalDate()) candidate.plusYears(1) else candidate
                text = text.replace(match.value, "")
            }
        }

        if (date == null) {
            DAY_ONLY_REGEX.find(text)?.let { match ->
                val day = match.groupValues[1].toIntOrNull() ?: return null
                val base = reference.toLocalDate().plusMonths((monthScope ?: 0).toLong())
                val candidate = safeDate(base.year, base.monthValue, day) ?: return null
                date = if (monthScope == null && candidate < reference.toLocalDate()) {
                    val nextMonth = reference.toLocalDate().plusMonths(1)
                    safeDate(nextMonth.year, nextMonth.monthValue, day) ?: return null
                } else {
                    candidate
                }
                text = text.replace(match.value, "")
            }
        }

        if (monthScope != null && date == null) return null

        val time = parseTime(text) ?: if (TIME_LIKE_REGEX.containsMatchIn(text)) return null else null
        val hasTime = time != null

        if (date == null && time == null) return null

        var resolvedDate = when {
            dayOffset != null -> reference.toLocalDate().plusDays(dayOffset)
            date != null -> date
            else -> reference.toLocalDate()
        }
        var resolvedTime = time ?: java.time.LocalTime.MIDNIGHT

        if (dayOffset == null && date == null && hasTime) {
            val candidate = LocalDateTime.of(resolvedDate, resolvedTime)
            if (!candidate.isAfter(reference)) {
                resolvedDate = resolvedDate.plusDays(1)
            }
        }

        if (explicitWeekday && hasTime) {
            val candidate = LocalDateTime.of(resolvedDate, resolvedTime)
            if (!candidate.isAfter(reference)) {
                resolvedDate = resolvedDate.plusDays(7)
            }
        }

        if (explicitWeekday && time == null && resolvedDate < reference.toLocalDate()) {
            resolvedDate = resolvedDate.plusDays(7)
        }

        return AgentResolvedTime(
            dateTime = LocalDateTime.of(resolvedDate, resolvedTime),
            hasTime = hasTime,
            deadlineOnly = deadlineOnly,
        )
    }

    fun format(resolved: AgentResolvedTime): String {
        val base = if (resolved.hasTime) {
            resolved.dateTime.format(dateTimeFormatter)
        } else {
            resolved.dateTime.toLocalDate().format(dateFormatter)
        }
        return if (resolved.deadlineOnly) "$base 前" else base
    }

    private fun parseTime(text: String): java.time.LocalTime? {
        COLON_TIME_REGEX.find(text)?.let { match ->
            val hour = match.groupValues[2].toIntOrNull() ?: return null
            val minute = match.groupValues[3].toIntOrNull() ?: return null
            return buildTime(match.groupValues[1], hour, minute) ?: return null
        }
        POINT_TIME_REGEX.find(text)?.let { match ->
            val rawHour = match.groupValues[2].toIntOrNull() ?: return null
            val minuteText = match.groupValues[3]
            val minute = when {
                minuteText == "半" -> 30
                minuteText.isBlank() -> 0
                else -> match.groupValues[4].toIntOrNull() ?: 0
            }
            return buildTime(match.groupValues[1], rawHour, minute)
        }
        return null
    }

    private fun buildTime(period: String, rawHour: Int, minute: Int): java.time.LocalTime? {
        if (minute !in 0..59) return null
        if (rawHour !in 0..23) return null
        var hour = rawHour
        when (period) {
            "凌晨" -> {
                if (hour == 12) hour = 0
                if (hour > 6) return null
            }
            "早上", "上午" -> {
                if (hour == 12) hour = 0
                if (hour > 11) return null
            }
            "中午" -> {
                if (hour in 11..13) {
                    hour = if (hour == 13) 13 else 12
                } else if (hour in 1..2) {
                    hour += 12
                } else {
                    return null
                }
            }
            "下午", "傍晚", "晚上", "夜里" -> {
                if (hour < 12) hour += 12
            }
            else -> {
                // 没有时段词时，1~6 点在中文里既可能指凌晨也可能指下午，不猜。
                if (rawHour in 1..6) return null
            }
        }
        if (hour !in 0..23) return null
        return java.time.LocalTime.of(hour, minute)
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = runCatching {
        LocalDate.of(year, month, day)
    }.getOrNull()

    private fun weekdayValue(text: String): Int? = when (text) {
        "一", "1" -> 1
        "二", "2" -> 2
        "三", "3" -> 3
        "四", "4" -> 4
        "五", "5" -> 5
        "六", "6" -> 6
        "日", "天", "7" -> 7
        else -> null
    }

    private fun normalize(expression: String): String {
        val fullWidth = buildString {
            for (char in expression) {
                append(
                    when (char) {
                        in '０'..'９' -> '0' + (char - '０')
                        '：' -> ':'
                        '；' -> ';'
                        '　' -> ' '
                        else -> char
                    }
                )
            }
        }
        return fullWidth
            .replace("星期", "周")
            .replace("礼拜", "周")
            .replace("明日", "明天")
            .replace("今日", "今天")
            .replace("点钟", "点")
            .replace(WHITESPACE_REGEX, "")
            .trim()
    }

    private val RELATIVE_DAYS = listOf(
        "大后天" to 3L,
        "后天" to 2L,
        "明天" to 1L,
        "今天" to 0L,
        "昨天" to -1L,
        "前天" to -2L,
    )

    private val WEEKDAY_REGEX = Regex("(下|本|这)?周([一二三四五六日天1-7])")
    private val MONTH_SCOPE_REGEX = Regex("(下个|下|本|这个|这)月")
    private val MONTH_DAY_REGEX = Regex("(\\d{1,2})月(\\d{1,2})(?:日|号)?")
    private val DAY_ONLY_REGEX = Regex("(\\d{1,2})(?:日|号)")
    private val COLON_TIME_REGEX =
        Regex("(凌晨|早上|上午|中午|下午|傍晚|晚上|夜里)?(\\d{1,2}):(\\d{2})")
    private val POINT_TIME_REGEX =
        Regex("(凌晨|早上|上午|中午|下午|傍晚|晚上|夜里)?(\\d{1,2})(?:点|时)(半|(\\d{1,2})分?)?")
    private val TIME_LIKE_REGEX = Regex("\\d{1,2}(?:点|时|:)")
    private val WHITESPACE_REGEX = Regex("\\s+")
}
