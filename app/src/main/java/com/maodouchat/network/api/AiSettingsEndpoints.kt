package com.maodouchat.network.api

import com.maodouchat.core.model.AiSettingsDto
import com.maodouchat.core.model.AiSettingsUpdateRequest
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal object AiSettingsEndpoints {
    suspend fun getAiSettings(token: String): Result<AiSettingsDto> =
        ApiService.send(
            Request.Builder()
                .url("${ApiConfig.BASE_URL}/api/ai/settings")
                .addHeader("Authorization", "Bearer $token")
                .get()
                .build(),
            AiSettingsDto.serializer()
        )

    suspend fun putAiSettings(token: String, request: AiSettingsUpdateRequest): Result<AiSettingsDto> =
        ApiService.send(
            Request.Builder()
                .url("${ApiConfig.BASE_URL}/api/ai/settings")
                .addHeader("Authorization", "Bearer $token")
                .put(
                    ApiService.json.encodeToString(AiSettingsUpdateRequest.serializer(), request)
                        .toRequestBody(ApiService.JSON_MEDIA)
                )
                .build(),
            AiSettingsDto.serializer()
        )
}
