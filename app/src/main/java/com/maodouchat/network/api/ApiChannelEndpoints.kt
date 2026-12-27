package com.maodouchat.network.api

import com.maodouchat.domain.groups.ChannelSettingsPolicy
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder

internal object ApiChannelEndpoints {
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

    suspend fun updateChannelUsername(
        token: String,
        chatId: String,
        username: String?,
    ): Result<String?> {
        if (chatId.isBlank()) return Result.failure(IllegalArgumentException("blank chatId"))
        val normalized = username?.let(ChannelSettingsPolicy::normalizeUsernameDraft)?.takeIf(String::isNotEmpty)
        val encodedChatId = URLEncoder.encode(chatId, Charsets.UTF_8.name())
        val payload = JSONObject().put("username", normalized ?: JSONObject.NULL).toString()
        val req = Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/chats/$encodedChatId/username")
            .header("Authorization", "Bearer $token")
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return ApiService.executeForText(req, "channel_username")
            .mapCatching { body -> ChannelSettingsPolicy.parseUpdatedUsername(body).getOrThrow() }
    }
}
