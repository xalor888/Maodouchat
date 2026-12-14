package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/** 账号级 AI 设置（非敏感项，跨设备同步）。API key / baseUrl 不在其中。 */
@Serializable
data class AiSettingsDto(
    val model: String = "",
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxTokens: Int = 4_096,
    val systemPrompt: String = "",
    val updatedAt: Long = 0,
)

@Serializable
data class AiSettingsUpdateRequest(
    val model: String? = null,
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxTokens: Int? = null,
    val systemPrompt: String? = null,
)
