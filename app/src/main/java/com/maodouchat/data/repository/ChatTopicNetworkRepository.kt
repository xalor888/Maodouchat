package com.maodouchat.data.repository

import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicReadState
import com.maodouchat.network.api.ChatTopicApi
import com.maodouchat.network.api.ChatTopicsSnapshot
import com.maodouchat.network.api.HttpChatTopicApiClient

internal class ChatTopicNetworkRepository(
    private val api: ChatTopicApi = HttpChatTopicApiClient(),
) {
    suspend fun getTopics(chatId: String, token: String? = null): Result<ChatTopicsSnapshot> =
        api.getTopics(token ?: currentAccessToken(), chatId)

    suspend fun createTopic(
        chatId: String,
        title: String,
        iconEmoji: String,
        token: String? = null,
    ): Result<ChatTopic> = api.createTopic(token ?: currentAccessToken(), chatId, title, iconEmoji)

    suspend fun updateTopic(
        chatId: String,
        topicId: String,
        title: String? = null,
        iconEmoji: String? = null,
        isPinned: Boolean? = null,
        isClosed: Boolean? = null,
        token: String? = null,
    ): Result<ChatTopic> = api.updateTopic(
        token = token ?: currentAccessToken(),
        chatId = chatId,
        topicId = topicId,
        title = title,
        iconEmoji = iconEmoji,
        isPinned = isPinned,
        isClosed = isClosed,
    )

    suspend fun deleteTopic(
        chatId: String,
        topicId: String,
        token: String? = null,
    ): Result<Boolean> = api.deleteTopic(token ?: currentAccessToken(), chatId, topicId)

    suspend fun assignMessage(
        chatId: String,
        messageId: String,
        topicId: String?,
        token: String? = null,
    ): Result<Long> = api.assignMessage(token ?: currentAccessToken(), chatId, messageId, topicId)

    suspend fun updateTopicReadState(
        chatId: String,
        topicId: String,
        lastReadMessageId: String? = null,
        markedUnread: Boolean = false,
        token: String? = null,
    ): Result<ChatTopicReadState> = api.updateTopicReadState(
        token = token ?: currentAccessToken(),
        chatId = chatId,
        topicId = topicId,
        lastReadMessageId = lastReadMessageId,
        markedUnread = markedUnread,
    )

    suspend fun markAllTopicsRead(
        chatId: String,
        token: String? = null,
    ): Result<List<ChatTopicReadState>> = api.markAllTopicsRead(
        token = token ?: currentAccessToken(),
        chatId = chatId,
    )
}
