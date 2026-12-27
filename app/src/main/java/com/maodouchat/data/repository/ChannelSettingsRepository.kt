package com.maodouchat.data.repository

import com.maodouchat.core.model.ChatDto
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import com.maodouchat.domain.groups.ChannelSettingsPolicy
import com.maodouchat.network.api.ApiChannelEndpoints
import com.maodouchat.network.api.ChannelDiscussionApi
import com.maodouchat.network.api.HttpChannelDiscussionApiClient

/**
 * 频道设置（公开 `@username` 与讨论群绑定）远端读写仓库。
 *
 * 构造器接受 lambda 便于纯 JVM 单测；调用方（UI）不直连网络客户端或令牌。
 */
internal class ChannelSettingsRepository(
    private val updateUsernameApi: suspend (String, String, String?) -> Result<String?> = { token, chatId, username ->
        ApiChannelEndpoints.updateChannelUsername(token, chatId, username)
    },
    private val getBindingApi: suspend (String, String) -> Result<ChannelDiscussionApi.Binding> = { token, channelId ->
        HttpChannelDiscussionApiClient().getBinding(token, channelId)
    },
    private val bindBindingApi: suspend (String, String, String) -> Result<ChannelDiscussionApi.Binding> =
        { token, channelId, groupId ->
            HttpChannelDiscussionApiClient().bindBinding(token, channelId, groupId)
        },
    private val unbindBindingApi: suspend (String, String) -> Result<Unit> = { token, channelId ->
        HttpChannelDiscussionApiClient().unbindBinding(token, channelId)
    },
    private val listChatsApi: suspend (String) -> Result<List<ChatDto>> = { token ->
        ChatNetworkRepository().chats(token)
    },
) {
    suspend fun updateUsername(
        token: String? = null,
        chatId: String,
        username: String?,
    ): Result<String?> = updateUsernameApi(token ?: currentAccessToken(), chatId, username)

    suspend fun getDiscussionBinding(
        token: String? = null,
        channelId: String,
    ): Result<ChannelDiscussionApi.Binding> = getBindingApi(token ?: currentAccessToken(), channelId)

    suspend fun bindDiscussionGroup(
        token: String? = null,
        channelId: String,
        groupId: String,
    ): Result<ChannelDiscussionApi.Binding> =
        bindBindingApi(token ?: currentAccessToken(), channelId, groupId)

    suspend fun unbindDiscussionGroup(
        token: String? = null,
        channelId: String,
    ): Result<Unit> = unbindBindingApi(token ?: currentAccessToken(), channelId)

    suspend fun listDiscussionCandidates(
        token: String? = null,
        channelId: String,
    ): Result<List<ChannelDiscussionCandidate>> =
        listChatsApi(token ?: currentAccessToken()).map { chats ->
            ChannelSettingsPolicy.candidateDiscussionGroups(chats, channelId)
        }
}
