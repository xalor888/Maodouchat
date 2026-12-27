package com.maodouchat.domain.messaging

// 错误码编解码簇：持久化错误码 `基码:秒数` 后缀的解析、比较与编码。
internal object AiCostErrorCodeCodec {

    const val MAX_RETRY_AFTER_SECONDS = 86_400L

    fun clampRetryAfterSeconds(seconds: Long?): Long? =
        seconds?.takeIf { it > 0L }?.coerceAtMost(MAX_RETRY_AFTER_SECONDS)

    /**
     * 持久化错误码可带 `RATE_LIMITED:45` 后缀秒数；比较 / 策略只看基码。
     */
    fun baseErrorCode(errorCode: String?): String {
        val raw = (errorCode ?: "").trim()
        if (raw.isEmpty()) return ""
        val head = raw.substringBefore(':').trim().uppercase()
        return head.ifBlank { raw.uppercase() }
    }

    fun embeddedRetryAfterSeconds(errorCode: String?): Long? {
        val raw = (errorCode ?: "").trim()
        val sep = raw.indexOf(':')
        if (sep <= 0 || sep >= raw.lastIndex) return null
        return clampRetryAfterSeconds(raw.substring(sep + 1).trim().toLongOrNull())
    }

    fun encodeErrorCode(base: String, retryAfterSeconds: Long? = null): String {
        val clean = baseErrorCode(base).ifBlank { base.trim().uppercase() }
        val seconds = clampRetryAfterSeconds(retryAfterSeconds)
        return if (seconds != null &&
            (clean == AiCostVisibilityPolicy.ERROR_RATE_LIMIT ||
                clean == AiCostVisibilityPolicy.ERROR_QUOTA ||
                clean.startsWith("RATE_LIMIT"))
        ) {
            "$clean:$seconds"
        } else {
            clean
        }
    }
}
