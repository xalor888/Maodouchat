package com.maodouchat.domain.messaging

/**
 * 工具结果超长裁剪：截断后仍要能看出「被截过」。
 *
 * 旧实现直接 `take(n)`，模型拿到半句话、用户只看到 80 字卡片，
 * 两边都不知道结果被砍。这里在最前面放一行公告（原文长度、保留长度），
 * 保证公告落在 UI `take(80)` 与模型上下文的最前面，同时总长不超过上限。
 * 切点落在代理对中间时回退一个 UTF-16 单元，避免产出孤立代理。
 */
object AgentToolResultClip {

    const val TRUNCATION_PREFIX: String = "[工具输出已截断"

    fun noticeFor(kept: Int, total: Int): String =
        "$TRUNCATION_PREFIX：原文 $total 字符，仅保留前 $kept 字符]\n"

    fun isTruncated(text: String): Boolean = text.startsWith(TRUNCATION_PREFIX)

    fun apply(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        var keep = maxChars
        repeat(4) {
            val safe = safeCut(text, keep)
            val candidate = noticeFor(safe, text.length) + text.substring(0, safe)
            if (candidate.length <= maxChars) return candidate
            keep = safe - (candidate.length - maxChars)
            if (keep <= 0) return noticeFor(0, text.length).take(maxChars)
        }
        val safe = safeCut(text, maxChars.coerceAtLeast(0))
        return noticeFor(safe, text.length).take((maxChars - safe).coerceAtLeast(0)) + text.substring(0, safe)
    }

    private fun safeCut(text: String, keep: Int): Int {
        val clamped = keep.coerceIn(0, text.length)
        return if (clamped in 1 until text.length && Character.isHighSurrogate(text[clamped - 1])) {
            clamped - 1
        } else {
            clamped
        }
    }
}
