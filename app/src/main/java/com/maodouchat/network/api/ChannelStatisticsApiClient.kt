package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelStatisticsRemoteDto
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.net.URLEncoder

interface ChannelStatisticsApi {
    suspend fun getStatistics(token: String, channelId: String): Result<ChannelStatisticsRemoteDto>
}

class HttpChannelStatisticsApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val execute: suspend (Request) -> Result<String> = { request ->
        ApiService.executeForText(request, "channel_statistics")
    },
) : ChannelStatisticsApi {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun getStatistics(
        token: String,
        channelId: String,
    ): Result<ChannelStatisticsRemoteDto> {
        val cleanChannelId = channelId.trim()
        if (cleanChannelId.isEmpty()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(cleanChannelId, Charsets.UTF_8.name())
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$base/api/channels/$encodedChannelId/statistics")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                val body = execute(request).getOrThrow()
                val parsed = parseChannelStatistics(body, cleanChannelId, json)
                    ?: error("channel statistics parse failed")
                Result.success(parsed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }
}

internal fun parseChannelStatistics(
    body: String,
    fallbackChannelId: String,
    json: Json = Json { ignoreUnknownKeys = true },
): ChannelStatisticsRemoteDto? = runCatching {
    val dto = json.decodeFromString(ChannelStatisticsRemoteDto.serializer(), body)
    val resolvedChannelId = dto.channelId.trim().ifEmpty { fallbackChannelId.trim() }
    if (resolvedChannelId.isEmpty()) return@runCatching null
    dto.copy(
        channelId = resolvedChannelId,
        totalPosts = dto.totalPosts.coerceAtLeast(0),
        postsLast7Days = dto.postsLast7Days.coerceAtLeast(0),
        postsPrevious7Days = dto.postsPrevious7Days.coerceAtLeast(0),
        postsLast30Days = dto.postsLast30Days.coerceAtLeast(0),
        totalViews = dto.totalViews.coerceAtLeast(0L),
        postsWithViews = dto.postsWithViews.coerceAtLeast(0),
        averageViewsPerPost = dto.averageViewsPerPost?.takeIf { it >= 0L },
        maxViews = dto.maxViews?.takeIf { it >= 0L },
        totalComments = dto.totalComments.coerceAtLeast(0),
        subscriberCount = dto.subscriberCount.coerceAtLeast(0),
        viewCountsByMessageId = dto.viewCountsByMessageId
            .filterKeys(String::isNotBlank)
            .mapValues { it.value.coerceAtLeast(0L) },
        commentCountsByMessageId = dto.commentCountsByMessageId
            .filterKeys(String::isNotBlank)
            .mapValues { it.value.coerceAtLeast(0) },
        generatedAtMs = dto.generatedAtMs.coerceAtLeast(0L),
    )
}.getOrNull()
