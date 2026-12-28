package com.maodouchat.data.repository

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ChannelStatisticsRemoteDto
import com.maodouchat.core.model.ChannelViewCountDto
import com.maodouchat.core.model.Message
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import com.maodouchat.domain.groups.ChannelStatisticsSnapshot
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

data class ChannelStatisticsLoadResult(
    val snapshot: ChannelStatisticsSnapshot,
    val viewsLoadFailedCount: Int = 0,
    val discussionBound: Boolean? = null,
    val serverAggregateApplied: Boolean = false,
)

internal class ChannelStatisticsRepository(
    private val resolveToken: () -> String? = { currentAccessToken().takeIf(String::isNotBlank) },
    private val fetchRemoteStatistics: (suspend (token: String, chatId: String) -> Result<ChannelStatisticsRemoteDto>)? = null,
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
            val localReplyCounts = if (eligibleIds.isEmpty()) {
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

            val token = resolveToken()?.takeIf(String::isNotBlank)
            val remoteStatistics = if (token != null && fetchRemoteStatistics != null) {
                try {
                    fetchRemoteStatistics.invoke(token, chatId).getOrNull()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val replyCounts = if (remoteStatistics != null) {
                localReplyCounts + remoteStatistics.commentCountsByMessageId
            } else {
                localReplyCounts
            }

            val viewCandidates = ChannelStatisticsPolicy.selectMessagesForViewLookup(
                messages = eligiblePosts,
                maxCount = maxViewFetches,
            ).filter { message -> message.id !in remoteStatistics?.viewCountsByMessageId.orEmpty() }
            val viewCounts = remoteStatistics?.viewCountsByMessageId.orEmpty().toMutableMap()
            var viewsFailedCount = 0

            if (token != null && viewCandidates.isNotEmpty()) {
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
            } else if (token == null && viewCandidates.isNotEmpty()) {
                viewsFailedCount = viewCandidates.size
            }

            val discussionBound = if (token != null) {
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

            val computedSnapshot = ChannelStatisticsPolicy.compute(
                messages = messages,
                viewCounts = viewCounts,
                replyCountByMessageId = replyCounts,
                subscriberCount = subscriberCount,
                nowEpochMs = nowProvider(),
                sampleLimit = sampleLimit,
                zoneId = zoneIdProvider(),
                viewCandidatePosts = maxOf(viewCandidates.size, remoteStatistics?.viewCountsByMessageId?.size ?: 0),
            )
            val serverAggregateApplied = remoteStatistics != null && computedSnapshot.sampleTruncated
            val snapshot = if (serverAggregateApplied) {
                val totalViews = remoteStatistics.totalViews.coerceAtLeast(0L)
                val averageViewsPerPost = remoteStatistics.averageViewsPerPost ?: if (remoteStatistics.postsWithViews > 0) {
                    totalViews / remoteStatistics.postsWithViews
                } else {
                    null
                }
                computedSnapshot.copy(
                    totalPosts = remoteStatistics.totalPosts.coerceAtLeast(0),
                    postsLast7Days = remoteStatistics.postsLast7Days.coerceAtLeast(0),
                    postsPrevious7Days = remoteStatistics.postsPrevious7Days.coerceAtLeast(0),
                    postsLast30Days = remoteStatistics.postsLast30Days.coerceAtLeast(0),
                    totalViews = totalViews,
                    fetchedViewCountPosts = remoteStatistics.postsWithViews.coerceAtLeast(0),
                    averageViewsPerPost = averageViewsPerPost,
                    maxViews = remoteStatistics.maxViews,
                    totalReplies = remoteStatistics.totalComments.coerceAtLeast(0),
                    reachPercent = if (averageViewsPerPost != null && subscriberCount > 0) {
                        averageViewsPerPost.toDouble() / subscriberCount.toDouble() * 100.0
                    } else {
                        computedSnapshot.reachPercent
                    },
                    engagementRatePercent = null,
                )
            } else {
                computedSnapshot
            }
            Result.success(
                ChannelStatisticsLoadResult(
                    snapshot = snapshot,
                    viewsLoadFailedCount = viewsFailedCount,
                    discussionBound = discussionBound,
                    serverAggregateApplied = serverAggregateApplied,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private companion object {
        const val REPLY_QUERY_CHUNK_SIZE = 400
    }
}
