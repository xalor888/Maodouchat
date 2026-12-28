package com.maodouchat.server.service

import com.maodouchat.server.repository.CHANNEL_USERNAME_REGEX
import com.maodouchat.server.repository.ChannelJoinResult
import com.maodouchat.server.repository.ChannelSubscriptionRepository
import com.maodouchat.server.repository.ChannelUsernameUpdateResult
import com.maodouchat.server.repository.PublicChannelMetadata

/** 频道公开 @username 发现、自助订阅与用户名管理的领域门面。 */
class ChannelSubscriptionService(
    private val repository: ChannelSubscriptionRepository = ChannelSubscriptionRepository(),
) {
    fun isValidUsername(username: String): Boolean = CHANNEL_USERNAME_REGEX.matches(username)

    suspend fun findPublicChannel(username: String): PublicChannelMetadata? =
        repository.findPublicChannel(username)

    suspend fun joinChannel(username: String, userId: String, maxSubscribers: Int): ChannelJoinResult? =
        repository.joinChannel(username, userId, maxSubscribers)?.also { result ->
            if (result.newlyJoined) CacheService.invalidatePublicChannelsIfActive()
        }

    suspend fun updateChannelUsername(
        chatId: String,
        actorId: String,
        username: String?,
    ): ChannelUsernameUpdateResult = repository.updateChannelUsername(chatId, actorId, username).also { result ->
        if (result is ChannelUsernameUpdateResult.Updated && result.changed) {
            CacheService.invalidatePublicChannelsIfActive()
        }
    }
}
