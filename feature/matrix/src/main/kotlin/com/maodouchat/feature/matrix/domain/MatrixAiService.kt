package com.maodouchat.feature.matrix.domain

enum class MatrixAiAvailability {
    READY,
    MISSING_PROVIDER,
    CONSENT_REQUIRED,
    UNAVAILABLE,
}

/**
 * Thin port installed by the app shell. The Matrix feature never builds its own
 * HTTP client or reads model credentials; [com.maodouchat.ui.matrix.AppMatrixAiService]
 * implements this on top of the existing `LocalAiGateway`.
 */
interface MatrixAiService {
    fun availability(): MatrixAiAvailability

    suspend fun summarize(messages: List<MatrixMessage>): Result<String>

    suspend fun translate(text: String, targetLanguage: String): Result<String>

    suspend fun suggestReplies(messages: List<MatrixMessage>): Result<List<String>>
}

object MatrixAiServiceHolder {
    @Volatile
    var service: MatrixAiService? = null
}
