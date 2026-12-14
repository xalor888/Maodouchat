package com.maodouchat.server.plugins

import kotlinx.serialization.SerializationException

/**
 * 日志脱敏：畸形请求体的解析失败只允许记录字段路径（如 `$.password`），
 * 绝不记录字段值或原始请求体。
 *
 * 这里用白名单而不是"正则删掉密码字段"：黑名单会漏嵌套、漏大小写、漏未知字段，
 * 白名单只放行 `$` 与 `$.identifier` 链，其余一律丢弃。
 */
internal object LogRedaction {
    private const val MAX_FIELD_PATH_CHARS = 120

    /** `$`、`$.a`、`$.a.b`；标识符仅 ASCII 字母/数字/下划线且不以数字开头。 */
    private val FIELD_PATH = Regex("""^\$(?:\.[A-Za-z_][A-Za-z0-9_]*)*$""")

    /**
     * kotlinx.serialization 的路径标记，如 `at path: $.email` / `Unresolved input: $.password`。
     * 捕获组本身只匹配白名单字符，冒号后的标点/字段值不会被吞进来。
     */
    private val PATH_MARKER =
        Regex("""(?:at path: |Unresolved input: )(\$(?:\.[A-Za-z_][A-Za-z0-9_]*)*)""")

    fun safeFieldPath(t: String?): String? {
        val path = t ?: return null
        if (path.isEmpty() || path.length > MAX_FIELD_PATH_CHARS) return null
        return path.takeIf(FIELD_PATH::matches)
    }

    /** 仅从 SerializationException 的 message 中抽取合法字段路径；其他异常返回 null。 */
    fun fieldPath(e: Throwable?): String? {
        if (e !is SerializationException) return null
        val raw = PATH_MARKER.find(e.message.orEmpty())?.groupValues?.getOrNull(1) ?: return null
        return safeFieldPath(raw)
    }
}
