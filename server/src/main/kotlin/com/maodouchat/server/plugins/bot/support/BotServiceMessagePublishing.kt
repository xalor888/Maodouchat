package com.maodouchat.server.plugins

import com.maodouchat.server.model.MessageResponse
import com.maodouchat.server.repository.ChannelPublishForbiddenException
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.Published
import com.maodouchat.server.repository.ServiceMessageRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.UserSyncRepository
import com.maodouchat.server.repository.blockedEitherWayIds
import com.maodouchat.server.repository.publish
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * Bot 发送端点的异常收口：频道发布权限拒绝必须透传到 StatusPages 的 403，
 * 不能被各路由习惯性的 runCatching（失败转 400）吞掉。
 */
internal inline fun <T> runCatchingBotPublish(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (error: ChannelPublishForbiddenException) {
        throw error
    } catch (error: Throwable) {
        Result.failure(error)
    }

/** Publishes durable bot plaintext and wakes recipients selected by route block policy. */
internal suspend fun publishBotServiceMessage(
    userRepository: UserRepository,
    participantRepository: ConversationParticipantRepository,
    serviceMessageRepository: ServiceMessageRepository,
    json: Json,
    botId: String,
    chatId: String,
    messageId: String,
    content: String,
    timestamp: Long,
    type: String,
    excludedRecipientIds: Set<String> = emptySet(),
    userSyncRepository: UserSyncRepository = UserSyncRepository(),
): MessageResponse? {
    val participantIds = participantRepository.participantIds(chatId)
    val blockedIds = try {
        userRepository.blockedEitherWayIds(botId, participantIds)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptySet()
    }
    val recipients = participantIds.filterNotTo(linkedSetOf()) {
        it in blockedIds || it in excludedRecipientIds
    }
    val result = serviceMessageRepository.publish(
        id = messageId,
        chatId = chatId,
        botUserId = botId,
        content = content,
        timestamp = timestamp,
        type = type,
        recipientUserIds = recipients,
    )
    val published = result as? Published ?: return null
    publishInboxAvailableV2Wakeups(
        recipientUserIds = published.mailbox.recipientUserIds,
        json = json,
        userSyncRepository = userSyncRepository,
    )
    return published.message
}
