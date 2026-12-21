package com.maodouchat.domain.messaging

/**
 * Maps a model/provider failure to a user-facing error kind.
 *
 * The agent's HTTP layer returns raw `模型接口 401: {...}` style messages.
 * Those are useful in logs, but putting the body on the banner leaks
 * upstream JSON and often a key/provider detail. The banner keeps only
 * a stable category and the screen renders localized copy.
 */
object AgentErrorPresentationPolicy {

    enum class Kind {
        DISABLED,
        PROVIDER_MISSING,
        AUTH,
        CONTENT_TOO_LONG,
        QUOTA,
        RATE_LIMITED,
        TIMEOUT,
        NETWORK,
        SERVER,
        UPSTREAM,
        UNKNOWN,
    }

    fun classify(message: String?): Kind {
        val text = message.orEmpty().trim().lowercase()
        if (text.isBlank()) return Kind.UNKNOWN
        return when {
            text == AgentServiceMessagePolicy.AI_NOT_ENABLED.lowercase() -> Kind.DISABLED
            text == AgentServiceMessagePolicy.MISSING_PROVIDER.lowercase() -> Kind.PROVIDER_MISSING
            hasStatus(text, "401", "403") ||
                containsAny(text, "unauthorized", "forbidden", "invalid api key", "invalid_api_key", "authentication") ->
                Kind.AUTH
            hasStatus(text, "413") ||
                containsAny(
                    text,
                    "context_length_exceeded",
                    "maximum context length",
                    "context window",
                    "prompt is too long",
                    "input is too long",
                    "too many tokens",
                    "request too large",
                    "payload too large",
                    "content too large",
                    "reduce the length"
                ) ->
                Kind.CONTENT_TOO_LONG
            hasStatus(text, "402") ||
                containsAny(
                    text,
                    "insufficient_quota",
                    "quota exceeded",
                    "exceeded your current quota",
                    "payment required",
                    "billing",
                    "no credit",
                    "credit balance"
                ) ->
                Kind.QUOTA
            hasStatus(text, "429") || containsAny(text, "rate limit", "rate_limit", "too many requests") ->
                Kind.RATE_LIMITED
            containsAny(text, "timeout", "timed out", "socket timeout", "read timed") ->
                Kind.TIMEOUT
            containsAny(text, "unknownhost", "connectexception", "connection refused", "network", "failed to connect", "dns", "unable to resolve host") ->
                Kind.NETWORK
            hasStatus(text, "500", "502", "503", "504") ||
                containsAny(text, "server error", "bad gateway", "service unavailable", "gateway timeout") ->
                Kind.SERVER
            text.startsWith("模型接口") || text.startsWith("语音接口") -> Kind.UPSTREAM
            else -> Kind.UNKNOWN
        }
    }

    /**
     * 这些错误都能在「设置 → AI 与隐私」里修好，横幅应给一个直达入口；
     * 网络/限流/超时等重试类错误不引导改配置，避免把用户带偏。
     */
    fun offersSettingsAction(kind: Kind): Boolean = when (kind) {
        Kind.DISABLED, Kind.PROVIDER_MISSING, Kind.AUTH -> true
        else -> false
    }

    /** Status must be at the start (or after a known prefix), never inside an echoed JSON body. */
    private fun hasStatus(text: String, vararg codes: String): Boolean =
        codes.any { text.startsWith("$it ") || text.contains(" $it: ") }

    private fun containsAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it) }
}
