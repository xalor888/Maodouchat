package com.maodouchat.network.api

import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.net.URLEncoder
import java.time.LocalDate

interface ChannelStatisticsApi {
    suspend fun getStats(
        token: String,
        channelId: String,
        timezone: String? = null,
    ): Result<ChannelStatisticsDto>
}

class HttpChannelStatisticsApiClient(
    private val baseUrl: () -> String = { ApiConfig.BASE_URL },
    private val execute: suspend (Request) -> Result<String> = { req ->
        ApiService.executeForText(req, "channel_statistics")
    },
) : ChannelStatisticsApi {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun getStats(
        token: String,
        channelId: String,
        timezone: String?,
    ): Result<ChannelStatisticsDto> {
        val cleanChannelId = channelId.trim()
        if (cleanChannelId.isEmpty()) return Result.failure(IllegalArgumentException("blank channelId"))
        val base = baseUrl().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val encodedChannelId = URLEncoder.encode(cleanChannelId, Charsets.UTF_8.name())
        val cleanTimezone = timezone?.trim()?.takeIf(String::isNotEmpty)
        val url = if (cleanTimezone != null) {
            val encodedTimezone = URLEncoder.encode(cleanTimezone, Charsets.UTF_8.name())
            "$base/api/channels/$encodedChannelId/stats?timezone=$encodedTimezone"
        } else {
            "$base/api/channels/$encodedChannelId/stats"
        }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                val body = execute(req).getOrThrow()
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
): ChannelStatisticsDto? = runCatching {
    val dto = json.decodeFromString(ChannelStatisticsDto.serializer(), body)
    val resolvedChannelId = dto.channelId.trim().ifEmpty { fallbackChannelId.trim() }
    if (resolvedChannelId.isEmpty()) return@runCatching null
    if (dto.generatedAt < 0L) return@runCatching null
    if (dto.subscriberCount < 0 || dto.adminCount < 0) return@runCatching null
    if (dto.totalPosts < 0 || dto.postsLast7Days < 0 || dto.postsPrevious7Days < 0 || dto.postsLast30Days < 0) {
        return@runCatching null
    }
    if (!dto.averagePostsPerDay7d.isFinite() || dto.averagePostsPerDay7d < 0.0) return@runCatching null
    if (dto.totalViews < 0L || dto.viewCountPosts < 0) return@runCatching null
    val averageViewsPerPost = dto.averageViewsPerPost
    if (averageViewsPerPost != null && averageViewsPerPost < 0L) return@runCatching null
    val maxViews = dto.maxViews
    if (maxViews != null && maxViews < 0L) return@runCatching null
    val reachPercent = dto.reachPercent
    if (reachPercent != null && (!reachPercent.isFinite() || reachPercent < 0.0)) {
        return@runCatching null
    }
    for (point in dto.dailyActivity14d) {
        if (point.postCount < 0) return@runCatching null
        if (point.date.isBlank()) return@runCatching null
        LocalDate.parse(point.date)
    }
    for (post in dto.topPosts) {
        if (post.messageId.isBlank() || post.viewCount < 0L) return@runCatching null
    }
    dto.copy(
        channelId = resolvedChannelId,
        timezone = dto.timezone.trim().ifEmpty { "UTC" },
    )
}.getOrNull()
