package com.maodouchat.server.model

import kotlinx.serialization.Serializable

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
