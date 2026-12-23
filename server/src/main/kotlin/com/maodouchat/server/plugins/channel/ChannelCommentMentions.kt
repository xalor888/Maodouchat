package com.maodouchat.server.plugins

/**
 * 频道评论里的 `@提及` 解析（B7 剩余项）。
 *
 * 只做**纯文本 → 用户名列表**这一件事，便于单测覆盖边界：
 * - 用户名规则与 `users.username` 一致：3..32 位、字母/数字/下划线（首字符不为数字）；
 * - 同一条评论里重复提及同一人**去重**（保持首次出现顺序）；
 * - 最多返回 [MAX_MENTIONS] 个，避免一条评论触发大量通知（防滥用）；
 * - 邮箱式 `a@b.com` 里的 `@b` 不会被误判——因为要求 `@` 前不能紧跟字母数字（见 [REGEX] 的 `(?<![\w])`）。
 *
 * 边界（刻意不做）：
 * - 不校验被提及者**是否存在**、是否是频道成员——那是调用方查库后的职责；
 * - 不解析 Markdown/富文本，评论正文按纯文本处理。
 */
internal object ChannelCommentMentions {

    /** 单条评论最多触发多少个提及通知。 */
    const val MAX_MENTIONS: Int = 10

    private const val MIN_LEN = 3
    private const val MAX_LEN = 32

    /**
     * 尾部也要加 `(?![A-Za-z0-9_])`：否则 `@` + 33 个字符会被**前缀匹配**成 32 位用户名，
     * 把一个非法超长串当成合法提及（首版就踩了这个，测试直接抓到）。
     */
    private val REGEX = Regex(
        "(?<![A-Za-z0-9_])@([A-Za-z][A-Za-z0-9_]{${MIN_LEN - 1},${MAX_LEN - 1}})(?![A-Za-z0-9_])",
    )

    /** 提取用户名（小写化、去重、保持出现顺序、最多 [MAX_MENTIONS] 个）。 */
    fun parse(text: String): List<String> {
        if (text.isEmpty() || '@' !in text) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in REGEX.findAll(text)) {
            seen += match.groupValues[1].lowercase()
            if (seen.size >= MAX_MENTIONS) break
        }
        return seen.toList()
    }
}
