package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ApiException

// Explore 错误文案：服务端内部 code / 内部错误详情不得直接展示给用户。
object ExploreErrorDisplayPolicy {

    fun message(error: Throwable?, fallback: String): String {
        val api = error as? ApiException
            ?: return error?.message?.takeIf { it.isNotBlank() } ?: fallback
        val raw = api.serverMessage?.trim().orEmpty()
        if (raw.isBlank()) return fallback
        if (isInternalCode(api.serverCode) || isInternalCode(raw)) return fallback
        return raw
    }

    fun isInternalCode(value: String?): Boolean {
        val text = value?.trim().orEmpty()
        if (text.isBlank()) return false
        if (text.startsWith("internal_error:", ignoreCase = true)) return true
        // Debug 500 responses append the cause ("服务器内部错误: ..."); never show that detail.
        if (text.contains("服务器内部错误")) return true
        // Human-readable server copy is usually Chinese or a sentence with spaces/punctuation.
        if (text.any { it.code > 0x7F }) return false
        if (!text.contains('_')) return false
        return INTERNAL_CODE_PATTERN.matches(text)
    }

    private val INTERNAL_CODE_PATTERN = Regex("[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)+(:[A-Za-z0-9-]+)?")
}
