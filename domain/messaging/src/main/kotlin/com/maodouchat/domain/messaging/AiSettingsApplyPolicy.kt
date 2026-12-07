package com.maodouchat.domain.messaging

/** 把账号级 AI 设置覆盖到本机某个 provider 端点，返回新副本（不改密钥与地址）。 */
object AiSettingsApplyPolicy {
    fun apply(
        provider: LocalAiProvider,
        model: String,
        temperature: Double?,
        topP: Double?,
        maxTokens: Int,
    ): LocalAiProvider {
        val normalizedModel = AiSettingsSyncPolicy.normalizeModel(model)
        return provider.copy(
            model = normalizedModel.ifBlank { provider.model },
            temperature = temperature,
            topP = topP,
            maxTokens = AiSettingsSyncPolicy.clampMaxTokens(maxTokens),
        )
    }
}
