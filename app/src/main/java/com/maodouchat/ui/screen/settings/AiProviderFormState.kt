package com.maodouchat.ui.screen.settings

import android.content.Context
import android.widget.Toast
import com.maodouchat.R
import com.maodouchat.ai.agent.AiSettingsSync
import com.maodouchat.ai.agent.LocalAiProviderStore
import com.maodouchat.domain.messaging.AiProviderFormPolicy
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProvider

internal data class AiProviderFormDraft(
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val protocol: LocalAiProtocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
    val organization: String = "",
    val anthropicVersion: String = "2023-06-01",
    val extraHeadersJson: String = "{}",
    val temperature: String = "",
    val topP: String = "",
    val maxTokens: String = "4096",
    val contextWindowTokens: String = "128000",
    val historyMessageLimit: String = "24",
    val timeoutSeconds: String = "120",
    val stream: Boolean = true,
    val supportsVision: Boolean = false,
) {
    fun applyTo(base: LocalAiProvider): LocalAiProvider = base.copy(
        name = AiProviderFormPolicy.normalizeName(name, base.name),
        baseUrl = AiProviderFormPolicy.normalizeBaseUrl(baseUrl),
        model = model.trim(),
        apiKey = apiKey.trim(),
        protocol = protocol,
        organization = organization.trim(),
        anthropicVersion = AiProviderFormPolicy.normalizeAnthropicVersion(anthropicVersion),
        extraHeadersJson = AiProviderFormPolicy.normalizeExtraHeaders(extraHeadersJson),
        temperature = AiProviderFormPolicy.parseTemperature(temperature),
        topP = AiProviderFormPolicy.parseTopP(topP),
        maxTokens = AiProviderFormPolicy.parseMaxTokens(maxTokens),
        contextWindowTokens = AiProviderFormPolicy.parseContextWindow(contextWindowTokens),
        historyMessageLimit = AiProviderFormPolicy.parseHistoryLimit(historyMessageLimit),
        timeoutSeconds = AiProviderFormPolicy.parseTimeout(timeoutSeconds),
        stream = stream,
        supportsVision = supportsVision,
    )

    companion object {
        fun fromProvider(provider: LocalAiProvider?): AiProviderFormDraft = AiProviderFormDraft(
            name = provider?.name.orEmpty(),
            baseUrl = provider?.baseUrl.orEmpty(),
            model = provider?.model.orEmpty(),
            apiKey = provider?.apiKey.orEmpty(),
            protocol = provider?.protocol ?: LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
            organization = provider?.organization.orEmpty(),
            anthropicVersion = provider?.anthropicVersion?.ifBlank { "2023-06-01" } ?: "2023-06-01",
            extraHeadersJson = provider?.extraHeadersJson?.ifBlank { "{}" } ?: "{}",
            temperature = provider?.temperature?.toString().orEmpty(),
            topP = provider?.topP?.toString().orEmpty(),
            maxTokens = (provider?.maxTokens ?: 4096).toString(),
            contextWindowTokens = (provider?.contextWindowTokens ?: 128000).toString(),
            historyMessageLimit = (provider?.historyMessageLimit ?: 24).toString(),
            timeoutSeconds = (provider?.timeoutSeconds ?: 120).toString(),
            stream = provider?.stream ?: true,
            supportsVision = provider?.supportsVision ?: false,
        )
    }
}

internal fun saveLocalAiProviderDraft(
    context: Context,
    draft: AiProviderFormDraft,
) {
    val current = LocalAiProviderStore.activeProvider(context)
        ?: LocalAiProviderStore.newProviderDraft(draft.protocol)
    LocalAiProviderStore.upsertProvider(context, draft.applyTo(current))
    Toast.makeText(context, R.string.agent_provider_saved, Toast.LENGTH_SHORT).show()
    AiSettingsSync.pushAsync(context)
}
