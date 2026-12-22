package com.maodouchat.feature.matrix.domain

import java.util.Locale

/**
 * Context shaping and result cleanup for the Matrix AI actions.
 *
 * The actual model call is delegated to the app shell so Matrix reuses the
 * existing provider store, consent gate and network client. This object only
 * contains the deterministic rules that can be unit-tested without Android.
 */
object MatrixAiPolicy {
    const val MAX_CONTEXT_MESSAGES = 40
    const val MAX_MESSAGE_CHARS = 800
    const val MAX_REPLY_SUGGESTIONS = 3

    fun contextMessages(
        messages: List<MatrixMessage>,
        anchorEventId: String? = null,
        limit: Int = MAX_CONTEXT_MESSAGES,
    ): List<MatrixMessage> {
        val usable = messages.filter { message ->
            message.body.isNotBlank() &&
                !message.decryptionFailed &&
                // 与主应用 buildSummaryAiContextMessages 的取舍一致：只把真实文本
                // 交给模型，图片/文件的消息体只是文件名或 [图片] 占位，不是对话内容。
                (message.kind == MatrixMessageKind.TEXT || message.kind == MatrixMessageKind.NOTICE) &&
                message.sendState != MatrixMessage.SendState.FAILED
        }
        val anchored = if (anchorEventId != null) {
            val index = usable.indexOfFirst { it.eventId == anchorEventId }
            if (index >= 0) usable.take(index + 1) else usable
        } else {
            usable
        }
        return anchored.takeLast(limit.coerceAtLeast(1))
    }

    fun promptText(message: MatrixMessage): String =
        message.body.trim().take(MAX_MESSAGE_CHARS)

    fun cleanSuggestions(raw: List<String>): List<String> {
        val cleaned = raw.map(::cleanSuggestion).filter { it.isNotBlank() }
        return cleaned.distinctBy { it.lowercase(Locale.ROOT) }.take(MAX_REPLY_SUGGESTIONS)
    }

    fun nonBlankResult(raw: String?): String? = raw?.trim()?.takeIf { it.isNotBlank() }

    fun translateTargetFor(appLanguageMode: String): String =
        if (appLanguageMode.lowercase(Locale.ROOT).startsWith("en")) "English" else "中文"

    private fun cleanSuggestion(raw: String): String {
        var value = raw.trim()
        value = value.removePrefix("-").removePrefix("*").trim()
        value = LEADING_NUMBER.replace(value, "").trim()
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            value = value.substring(1, value.length - 1).trim()
        }
        return value.take(MAX_MESSAGE_CHARS)
    }

    private val LEADING_NUMBER = Regex("^\\d+[.)、]\\s*")
}
