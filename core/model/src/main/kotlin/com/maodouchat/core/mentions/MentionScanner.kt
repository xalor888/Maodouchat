package com.maodouchat.core.mentions

/**
 * `@提及` 的**唯一解析实现**（服务端通知与客户端高亮共用）。
 *
 * 放在 `core/model` 而不是各端各写一份：用户名规则一旦两侧不一致，就会出现
 * "服务端认为提到了、客户端没高亮"（或反之）这种极难排查的偏差。
 *
 * 规则（与 `users.username` 一致）：
 * - 长度 3..32；
 * - 字符集 `[A-Za-z0-9_]`，首字符不能是数字；
 * - `@` 前不能紧邻字母/数字/下划线（**排除邮箱 `a@b.com`**）；
 * - 命中后必须立刻结束（不能是更长串的前缀，否则 `@`+33 个字符会被截成合法 32 位）。
 *
 * 刻意不做：校验用户名是否存在、是否本频道成员——那是调用方查库后的职责。
 */
object MentionScanner {

    /** 单条文本最多返回多少个提及（防通知风暴 / 渲染开销）。 */
    const val MAX_MENTIONS: Int = 10

    private const val MIN_LEN = 3
    private const val MAX_LEN = 32

    private val REGEX = Regex(
        "(?<![A-Za-z0-9_])@([A-Za-z][A-Za-z0-9_]{${MIN_LEN - 1},${MAX_LEN - 1}})(?![A-Za-z0-9_])",
    )

    /**
     * 一处命中：用户名（小写）与它在原文中的**字符区间**（含 `@`）。
     *
     * 客户端用它做高亮，服务端用 [name] 做通知。
     */
    data class Match(val name: String, val start: Int, val end: Int)

    /**
     * 扫描**全部**命中（按出现顺序、**不去重**，便于逐处高亮）。
     *
     * 这里**不设上限**：上限属于"通知多少人"的业务规则（见 [parse]），不属于"文本里有哪些 @提及"
     * 这一事实。早先把 [MAX_MENTIONS] 也加在这里，导致两个真实缺陷：
     * 1. 第 11 处起的高亮消失（明明写了 @，界面上却是普通文本）；
     * 2. 更糟的是 [parse] 在截断**之后**才去重——一句 `@alice` 重复 10 次再 `@bob`，
     *    配额全被重复项吃掉，`bob` 收不到通知。
     *
     * 单条评论最长 2000 字符、用户名最短 3 字符，所以全扫最多几百个匹配，不存在性能问题。
     */
    fun scan(text: String): List<Match> {
        if (text.isEmpty() || '@' !in text) return emptyList()
        val out = ArrayList<Match>(4)
        for (m in REGEX.findAll(text)) {
            out += Match(
                name = m.groupValues[1].lowercase(),
                start = m.range.first,
                end = m.range.last + 1,
            )
        }
        return out
    }

    /**
     * 提取用户名列表（小写、**先去重**、保持首次出现顺序、最多 [MAX_MENTIONS] 个）。
     *
     * 上限放在去重**之后**：配额应当按"人"计，而不是按"出现次数"计。
     */
    fun parse(text: String): List<String> = scan(text).map { it.name }.distinct().take(MAX_MENTIONS)
}
