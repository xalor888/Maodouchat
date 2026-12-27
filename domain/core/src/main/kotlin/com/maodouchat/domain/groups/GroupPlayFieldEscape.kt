package com.maodouchat.domain.groups

/**
 * 群玩法编解码共用的字段转义（G328c 从 `GroupPlayPolicy` 提出为包内共享）。
 *
 * 原先它是 `GroupPlayPolicy` 的两个私有函数；把模式编解码拆到
 * `GroupPlayClassicPolicy` / `GroupPlayMode*` 之后，各处都要用同一套转义：
 * 复制两份会让「`|`/`^` 的转义规则」有两个可能漂移的定义，所以提到这里。
 */
object GroupPlayFieldEscape {
    fun esc(s: String): String = s.replace("|", "\u0001").replace("^", "\u0002")
    fun unesc(s: String): String = s.replace("\u0001", "|").replace("\u0002", "^")

    internal fun formatTaggedMode(
        prefix: String,
        mode: String,
        hostLabel: String,
        suffix: String,
        maxLength: Int = DEFAULT_MODE_MAX_LENGTH,
        trim: Boolean = true,
    ): String {
        val normalized = (if (trim) mode.trim() else mode).take(maxLength)
        return "$prefix${esc(normalized)}|$hostLabel $suffix"
    }

    internal fun formatTaggedInt(
        prefix: String,
        value: Int,
        hostLabel: String,
        suffix: String,
    ): String = "$prefix$value|$hostLabel $suffix"

    internal fun parseTaggedMode(prefix: String, content: String): String? {
        if (!content.startsWith(prefix)) return null
        return unesc(content.removePrefix(prefix).substringBefore('|')).ifBlank { null }
    }

    internal fun parseTaggedRaw(prefix: String, content: String): String? {
        if (!content.startsWith(prefix)) return null
        return unesc(content.removePrefix(prefix).substringBefore('|'))
    }

    internal fun parseTaggedInt(prefix: String, content: String): Int? {
        if (!content.startsWith(prefix)) return null
        return unesc(content.removePrefix(prefix).substringBefore('|')).toIntOrNull()
    }

    internal fun formatEscapedPair(
        prefix: String,
        first: String,
        second: String,
        hostLabel: String,
        suffix: String,
    ): String = "$prefix${esc(first)}|${esc(second)}|$hostLabel $suffix"

    internal fun formatEscapedList(items: List<String>, maxItemLength: Int): String =
        items.joinToString("^") { esc(it.take(maxItemLength)) }

    internal fun parseEscapedList(body: String): List<String> =
        body.split('^').filter { it.isNotBlank() }.map { unesc(it) }

    internal fun parseEscapedPair(
        prefix: String,
        content: String,
        requireDelimiter: Boolean = true,
        requireFirst: Boolean = true,
        requireSecond: Boolean = false,
    ): Pair<String, String>? {
        if (!content.startsWith(prefix)) return null
        val body = content.removePrefix(prefix)
        if (requireDelimiter && !body.contains('|')) return null
        val first = unesc(body.substringBefore('|'))
        val second = unesc(body.substringAfter('|').substringBefore('|'))
        if (requireFirst && first.isBlank()) return null
        if (requireSecond && second.isBlank()) return null
        return first to second
    }

    private const val DEFAULT_MODE_MAX_LENGTH = 40
}
