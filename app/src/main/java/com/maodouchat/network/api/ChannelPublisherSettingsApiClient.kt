package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.core.model.UpdateChannelPublisherSettingsRequest
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

interface ChannelPublisherSettingsApi {
    suspend fun getSettings(token: String, channelId: String): Result<ChannelPublisherSettingsDto>

    suspend fun updateSettings(
        token: String,
        channelId: String,
        request: UpdateChannelPublisherSettingsRequest,
    ): Result<ChannelPublisherSettingsDto>
}

class HttpChannelPublisherSettingsApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "channel_publisher_settings")
    },
) : ChannelPublisherSettingsApi {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun getSettings(
        token: String,
        channelId: String,
    ): Result<ChannelPublisherSettingsDto> {
        val cleanChannelId = channelId.trim()
        if (cleanChannelId.isEmpty()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(cleanChannelId, Charsets.UTF_8.name())
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/publisher-settings")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                val body = execute(req).getOrThrow()
                val parsed = parseChannelPublisherSettings(body, cleanChannelId, json)
                    ?: error("channel publisher settings parse failed")
                Result.success(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    override suspend fun updateSettings(
        token: String,
        channelId: String,
        request: UpdateChannelPublisherSettingsRequest,
    ): Result<ChannelPublisherSettingsDto> {
        val cleanChannelId = channelId.trim()
        if (cleanChannelId.isEmpty()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(cleanChannelId, Charsets.UTF_8.name())
        val payload = json.encodeToString(UpdateChannelPublisherSettingsRequest.serializer(), request)
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/publisher-settings")
                    .header("Authorization", "Bearer $token")
                    .put(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                val body = execute(req).getOrThrow()
                val parsed = parseChannelPublisherSettings(body, cleanChannelId, json)
                    ?: error("channel publisher settings parse failed")
                Result.success(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}

internal fun parseChannelPublisherSettings(
    body: String,
    fallbackChannelId: String,
    json: Json = Json { ignoreUnknownKeys = true },
): ChannelPublisherSettingsDto? = runCatching {
    val dto = json.decodeFromString(ChannelPublisherSettingsDto.serializer(), body)
    if (dto.version < 0L) return@runCatching null
    val resolvedChannelId = dto.channelId.trim().ifEmpty { fallbackChannelId.trim() }
    if (resolvedChannelId.isEmpty()) return@runCatching null
    dto.copy(
        channelId = resolvedChannelId,
        version = dto.version.coerceAtLeast(0L),
        updatedAt = dto.updatedAt.coerceAtLeast(0L),
    )
}.getOrNull()
