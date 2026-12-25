package com.maodouchat.data.repository

import com.maodouchat.network.ApiService

/**
 * 频道联邦关注（B1 客户端面）的远端调用。
 *
 * 刻意很薄（不缓存、不重试）：订阅关系必须有服务端权威视图。
 * 三个方法都返回服务端原始 JSON 文本，解析交给 `ChannelFederationPolicy`。
 */
internal class ChannelFederationRepository(
    private val followersApi: suspend (String, String) -> Result<String> = { token, chatId ->
        ApiService.listChannelFederationFollowers(token, chatId)
    },
    private val followingApi: suspend (String, String) -> Result<String> = { token, chatId ->
        ApiService.listChannelFederationFollowing(token, chatId)
    },
    private val followApi: suspend (String, String, String) -> Result<String> = { token, chatId, actorUri ->
        ApiService.followChannelRemoteActor(token, chatId, actorUri)
    },
) {
    suspend fun followers(token: String? = null, chatId: String): Result<String> =
        followersApi(token ?: currentAccessToken(), chatId)

    suspend fun following(token: String? = null, chatId: String): Result<String> =
        followingApi(token ?: currentAccessToken(), chatId)

    suspend fun follow(token: String? = null, chatId: String, actorUri: String): Result<String> =
        followApi(token ?: currentAccessToken(), chatId, actorUri)
}
