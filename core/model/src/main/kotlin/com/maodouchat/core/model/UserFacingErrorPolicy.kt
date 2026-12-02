package com.maodouchat.core.model

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 把异常变成可展示给用户的一句话。
 *
 * 这里只做「能不能展示」的语言/技术特征判断，不做文案翻译；调用方先把自己语言的
 * 兜底文案传进来，网络/权限类再传对应的可操作文案。`ApiException.serverMessage`
 * 是服务端原始 `error` 字段，既可能是中文人话，也可能是 `internal_error:*`、
 * `group_member_limit_reached` 这类内部码，还可能带开发环境堆栈，不能默认透传。
 *
 * 纯 Kotlin，不依赖 Android，可在 JVM 单测里直接覆盖。
 */
object UserFacingErrorPolicy {

    enum class Kind {
        NETWORK,
        PERMISSION,
        OTHER,
    }

    /** 稳定内部 code 的形态：至少一个下划线的 ASCII token，或显式 internal_error 前缀。 */
    private val INTERNAL_TOKEN = Regex("[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)+(:[A-Za-z0-9.-]+)?")
    /** 嵌入句中的内部 token（如「操作失败: group_member_limit_reached」）。 */
    private val EMBEDDED_INTERNAL_TOKEN = Regex(
        "[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)+(:[A-Za-z0-9.-]+)?",
        RegexOption.IGNORE_CASE,
    )
    /** 开发/网络栈常见的英文技术短语；不是面向用户的完整句子。 */
    private val TECHNICAL_PHRASES = listOf(
        "socket closed",
        "socket timeout",
        "connection reset",
        "connection refused",
        "broken pipe",
        "timed out",
        "timeout",
        "no route to host",
        "unable to resolve host",
    )
    /** 异常类名/包名/堆栈片段：不是面向用户的文案。 */
    private val TECHNICAL_MARKERS = listOf(
        "Exception",
        "Throwable",
        "java.",
        "javax.",
        "kotlin.",
        "android.",
        "at ",
        "\n\t",
        "Traceback",
        "stacktrace",
        "stack trace",
    )
    private val JSON_MARKERS = listOf('{', '}', '[' , ']')
    /** 带协议/本机地址的串，中英文文案都不可信。 */
    private val SCHEME_OR_LOCAL_HOST = Regex(
        """(?:https?|wss?):\/\/|(?:\b\d{1,3}\.){3}\d{1,3}\b|(?:^|\s)(?:localhost|127\.0\.0\.1|0\.0\.0\.0)(?:\s|:|$)""",
        RegexOption.IGNORE_CASE,
    )
    /**
     * 裸域名（如 `api.example.com`）。
     *
     * 只对纯 ASCII 文本启用：`RegexOption.IGNORE_CASE` 下 `[a-z]{2,}` 会匹配任意
     * 字母，中文人话里的「2 名用户」曾被当成域名误杀（`名用户` 命中）。中文文本
     * 里出现 `.com` 这类片段的概率远低于人话被误伤，宁可放行人话。
     */
    private val BARE_HOST = Regex(
        """(?:^|\s)[a-z0-9.-]+\.[a-z]{2,}(?:\s|:|$|\/)""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(error: Throwable?): Kind {
        var current = error
        var permission = false
        while (current != null) {
            when (current) {
                is SecurityException -> permission = true
                is java.nio.file.AccessDeniedException -> permission = true
                is IOException,
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                is SocketTimeoutException -> return Kind.NETWORK
                is ApiException -> if (current.kind == ApiFailureKind.NETWORK || current.kind == ApiFailureKind.TIMEOUT) {
                    return Kind.NETWORK
                } else if (current.kind == ApiFailureKind.HTTP && current.statusCode == 401) {
                    return Kind.OTHER
                }
            }
            current = current.cause
        }
        return if (permission) Kind.PERMISSION else Kind.OTHER
    }

    /**
     * 解析异常对应的展示文案。
     *
     * @param error 原始异常，可为空
     * @param fallback 调用方按当前语言取好的兜底文案（必须非空）
     * @param networkFallback 网络/超时类的可操作文案；默认同 [fallback]
     * @param permissionFallback 权限类的可操作文案；默认同 [fallback]
     */
    fun resolve(
        error: Throwable?,
        fallback: String,
        networkFallback: String = fallback,
        permissionFallback: String = fallback,
    ): String {
        val safeFallback = fallback.trim().ifBlank { "操作失败，请稍后重试" }
        when (classify(error)) {
            Kind.NETWORK -> return networkFallback.trim().ifBlank { safeFallback }
            Kind.PERMISSION -> return permissionFallback.trim().ifBlank { safeFallback }
            Kind.OTHER -> Unit
        }
        return sanitizeDisplayedCopy(serverCopy(error), safeFallback)
    }

    /**
     * 只清洗已经拿到的字符串（例如状态里存着的历史 error.message），
     * 无法重新判断网络/权限，因此只做透传/回退。
     */
    fun sanitizeDisplayedCopy(raw: String?, fallback: String): String {
        val text = raw?.trim().orEmpty()
        val safeFallback = fallback.trim().ifBlank { "操作失败，请稍后重试" }
        if (text.isEmpty()) return safeFallback
        // 语言错配不在这里处理：既有约定（#2409 SecretChatStartFailureCopyTest）要求
        // 服务端的人话原样保留，哪怕界面语言不同；这里只负责挡内部码/技术串。
        if (!isSafeUserCopy(text)) return safeFallback
        return text
    }

    fun isSafeUserCopy(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_COPY_LENGTH) return false
        if (text.length <= MAX_SHORT_TOKEN_LENGTH &&
            text.none { it == ' ' || it == '\t' || it == '\n' } &&
            !containsCjk(text)
        ) {
            return false
        }
        if (text.startsWith("internal_error:", ignoreCase = true)) return false
        if (text.contains("服务器内部错误")) return false
        if (INTERNAL_TOKEN.matches(text)) return false
        if (EMBEDDED_INTERNAL_TOKEN.containsMatchIn(text)) return false
        if (text.contains("internal_error", ignoreCase = true)) return false
        if (text.contains("用户不存在:", ignoreCase = true)) return false
        if (text.contains("聊天不存在", ignoreCase = true)) return false
        if (text.contains("ImageIO", ignoreCase = true)) return false
        if (TECHNICAL_PHRASES.any { text.contains(it, ignoreCase = true) }) return false
        if (TECHNICAL_MARKERS.any { text.contains(it, ignoreCase = true) }) return false
        if (text.contains('\n') || text.contains('\t')) return false
        if (JSON_MARKERS.any { text.contains(it) }) return false
        if (SCHEME_OR_LOCAL_HOST.containsMatchIn(text)) return false
        if (!containsCjk(text) && BARE_HOST.containsMatchIn(text)) return false
        if (text.any { it.code in 0xD800..0xDFFF }) return false
        return true
    }

    private fun serverCopy(error: Throwable?): String? {
        var current = error
        while (current != null) {
            val api = current as? ApiException ?: break
            val code = api.serverCode?.trim().orEmpty()
            if (code.startsWith("internal_error:", ignoreCase = true) ||
                INTERNAL_TOKEN.matches(code) ||
                EMBEDDED_INTERNAL_TOKEN.containsMatchIn(code)
            ) {
                return null
            }
            val message = api.serverMessage?.trim().orEmpty()
            if (message.isNotEmpty()) return message
            current = api.cause
        }
        return error?.message?.trim()?.takeIf { it.isNotEmpty() }
                ?.takeUnless { it.startsWith("internal_error:", ignoreCase = true) }
    }

    private fun containsCjk(text: String): Boolean =
        text.any { c -> CJK_RANGES.any { c.code in it } }

    private const val MAX_COPY_LENGTH = 160
    private const val MAX_SHORT_TOKEN_LENGTH = 48
    private val CJK_RANGES = listOf(0x3000..0x303F, 0x4E00..0x9FFF, 0xFF00..0xFFEF)
}
