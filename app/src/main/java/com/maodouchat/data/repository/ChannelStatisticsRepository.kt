package com.maodouchat.data.repository

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import com.maodouchat.domain.groups.ChannelStatisticsSnapshot
import com.maodouchat.network.api.HttpChannelStatisticsApiClient
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

enum class ChannelStatisticsSource {
    SERVER_AUTHORITATIVE,
    LOCAL_FALLBACK,
}

data class ChannelStatisticsLoadResult(
    val snapshot: ChannelStatisticsSnapshot,
    val viewsLoadFailedCount: Int = 0,
    val discussionBound: Boolean? = null,
    val source: ChannelStatisticsSource = ChannelStatisticsSource.LOCAL_FALLBACK,
    val subscriberCount: Int? = null,
    val adminCount: Int? = null,
    val localInsightsTruncated: Boolean = false,
)

internal class ChannelStatisticsRepository(
    private val resolveToken: () -> String? = { currentAccessToken().takeIf(String::isNotBlank) },
    private val loadMessages: suspend (chatId: String, limit: Int) -> List<Message> = { chatId, limit ->
        AppRepositories.messages.getRecentMessages(chatId, limit)
    },
    private val loadReplyCounts: suspend (chatId: String, rootIds: List<String>) -> Map<String, Int> =
        { chatId, rootIds ->
            if (rootIds.isEmpty()) emptyMap()
            else rootIds.chunked(REPLY_QUERY_CHUNK_SIZE).fold(mutableMapOf()) { acc, chunk ->
                acc.putAll(AppRepositories.messages.getReplyCounts(chatId, chunk))
                acc
            }
        },
    private val fetchServerStats: suspend (token: String, chatId: String, timezone: String) -> Result<ChannelStatisticsDto> =
        { token, chatId, timezone ->
            HttpChannelStatisticsApiClient().getStats(token = token, channelId = chatId, timezone = timezone)
        },
    private val fetchViewCount: suspend (token: String, chatId: String, messageId: String) -> Result<ChannelViewCountDto> =
        { token, chatId, messageId ->
            ContactNetworkRepository().channelViewCount(token = token, chatId = chatId, messageId = messageId)
        },
    private val loadDiscussionBound: suspend (token: String, chatId: String) -> Boolean? = { token, chatId ->
        ChannelSettingsRepository().getDiscussionBinding(token = token, channelId = chatId)
            .getOrNull()
            ?.isBound
    },
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {

    suspend fun load(
        chatId: String,
        subscriberCount: Int,
        sampleLimit: Int = ChannelStatisticsPolicy.DEFAULT_SAMPLE_LIMIT,
        maxViewFetches: Int = ChannelStatisticsPolicy.MAX_VIEW_COUNT_FETCHES,
    ): Result<ChannelStatisticsLoadResult> {
        if (chatId.isBlank()) {
            return Result.failure(IllegalArgumentException("channel_id_blank"))
        }
        return try {
            val messages = loadMessages(chatId, sampleLimit)
            val eligiblePosts = messages.filter(ChannelStatisticsPolicy::isEligiblePost)
            val eligibleIds = eligiblePosts.map { it.id }.distinct()
            val replyCounts = if (eligibleIds.isEmpty()) {
                emptyMap()
            } else {
                try {
                    loadReplyCounts(chatId, eligibleIds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
            }

            val viewCandidates = ChannelStatisticsPolicy.selectMessagesForViewLookup(
                messages = eligiblePosts,
                maxCount = maxViewFetches,
            )
            val token = resolveToken()?.takeIf(String::isNotBlank)
            val nowEpochMs = nowProvider()
            val zoneId = zoneIdProvider()

            var skipLegacyRemoteFallback = false
            if (token != null) {
                val serverResult = try {
                    fetchServerStats(token, chatId, zoneId.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
                val serverDto = serverResult.getOrNull()
                if (serverDto != null) {
                    val localSnapshot = ChannelStatisticsPolicy.compute(
                        messages = messages,
                        viewCounts = emptyMap(),
                        replyCountByMessageId = replyCounts,
                        subscriberCount = subscriberCount,
                        nowEpochMs = nowEpochMs,
                        sampleLimit = sampleLimit,
                        zoneId = zoneId,
                        viewCandidatePosts = serverDto.viewCountPosts,
                    )
                    val mergedSnapshot = ChannelStatisticsPolicy.mergeWithServer(
                        localSnapshot = localSnapshot,
                        server = serverDto,
                        localMessages = messages,
                        localReplyCounts = replyCounts,
                    )
                    return Result.success(
                        ChannelStatisticsLoadResult(
                            snapshot = mergedSnapshot,
                            viewsLoadFailedCount = 0,
                            discussionBound = serverDto.discussionBound,
                            source = ChannelStatisticsSource.SERVER_AUTHORITATIVE,
                            subscriberCount = serverDto.subscriberCount,
                            adminCount = serverDto.adminCount,
                            localInsightsTruncated = localSnapshot.sampleTruncated,
                        ),
                    )
                }
                skipLegacyRemoteFallback = shouldSkipLegacyFallback(serverResult.exceptionOrNull())
            }

            val viewCounts = mutableMapOf<String, Long>()
            var viewsFailedCount = 0

            if (token != null && !skipLegacyRemoteFallback && viewCandidates.isNotEmpty()) {
                var abortRemaining = false
                for (message in viewCandidates) {
                    if (abortRemaining) {
                        viewsFailedCount++
                        continue
                    }
                    val result = try {
                        fetchViewCount(token, chatId, message.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    val dto = result.getOrNull()
                    if (dto != null) {
                        if (dto.ok && dto.count >= 0L) {
                            viewCounts[message.id] = dto.count
                        } else {
                            viewsFailedCount++
                        }
                    } else {
                        viewsFailedCount++
                        val status = (result.exceptionOrNull() as? ApiException)?.statusCode
                        if (status == 401 || status == 403 || status == 429) {
                            abortRemaining = true
                        }
                    }
                }
            } else if ((token == null || skipLegacyRemoteFallback) && viewCandidates.isNotEmpty()) {
                viewsFailedCount = viewCandidates.size
            }

            val discussionBound = if (token != null && !skipLegacyRemoteFallback) {
                try {
                    loadDiscussionBound(token, chatId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }

            val snapshot = ChannelStatisticsPolicy.compute(
                messages = messages,
                viewCounts = viewCounts,
                replyCountByMessageId = replyCounts,
                subscriberCount = subscriberCount,
                nowEpochMs = nowEpochMs,
                sampleLimit = sampleLimit,
                zoneId = zoneId,
                viewCandidatePosts = viewCandidates.size,
            )
            Result.success(
                ChannelStatisticsLoadResult(
                    snapshot = snapshot,
                    viewsLoadFailedCount = viewsFailedCount,
                    discussionBound = discussionBound,
                    source = ChannelStatisticsSource.LOCAL_FALLBACK,
                    localInsightsTruncated = snapshot.sampleTruncated,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun shouldSkipLegacyFallback(error: Throwable?): Boolean {
        val apiError = error as? ApiException ?: return false
        val status = apiError.statusCode
        val code = apiError.serverCode
        if (status == 401 || status == 403 || status == 429) return true
        if (status == 400 && code == "NOT_A_CHANNEL") return true
        if (status == 404 && code == "CHANNEL_NOT_FOUND") return true
        return false
    }

    private companion object {
        const val REPLY_QUERY_CHUNK_SIZE = 400
    }
}
