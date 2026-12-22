package com.maodouchat.ui.matrix

import android.content.Context
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.ai.agent.LocalAiGateway
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.feature.matrix.domain.MatrixAiAvailability
import com.maodouchat.feature.matrix.domain.MatrixAiPolicy
import com.maodouchat.feature.matrix.domain.MatrixAiService
import com.maodouchat.feature.matrix.domain.MatrixMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Matrix AI adapter over the existing local gateway.
 *
 * Deliberately does not create a second HTTP client, provider store or key
 * chain: availability, consent, model selection and transport all come from
 * the same objects the main chat screen uses.
 */
class AppMatrixAiService(
    context: Context,
) : MatrixAiService {

    private val app = context.applicationContext

    override fun availability(): MatrixAiAvailability {
        if (!LocalAiGateway.configured(app)) return MatrixAiAvailability.MISSING_PROVIDER
        if (
            !AiPrivacyPreferences.consentAccepted(app) ||
            !AiPrivacyPreferences.userEnabled(app)
        ) {
            return MatrixAiAvailability.CONSENT_REQUIRED
        }
        return MatrixAiAvailability.READY
    }

    override suspend fun summarize(messages: List<MatrixMessage>): Result<String> =
        withContext(Dispatchers.IO) {
            LocalAiGateway.summarize(app, messages.toAiContext(), style = "brief")
        }

    override suspend fun translate(text: String, targetLanguage: String): Result<String> =
        withContext(Dispatchers.IO) {
            LocalAiGateway.translate(app, text, targetLanguage)
        }

    override suspend fun suggestReplies(messages: List<MatrixMessage>): Result<List<String>> =
        withContext(Dispatchers.IO) {
            LocalAiGateway.suggestReplies(
                context = app,
                messages = messages.toAiContext(),
                tone = "friendly",
                count = MatrixAiPolicy.MAX_REPLY_SUGGESTIONS,
            )
        }

    private fun List<MatrixMessage>.toAiContext(): List<AiContextMessage> = map { message ->
        AiContextMessage(
            sender = message.senderName
                ?.takeIf { it.isNotBlank() }
                ?: message.senderId.substringBefore(':').removePrefix("@"),
            text = MatrixAiPolicy.promptText(message),
        )
    }
}
