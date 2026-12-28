package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message

/** Resolves the human-readable topic for a message without leaking message content. */
object ChatTopicNotificationPolicy {

    fun topicTitleForMessage(
        message: Message,
        data: ChatTopicStoreData,
    ): String? {
        val topicId = message.parsedMeta().topicId
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: data.messageTopicIds[message.id]
                ?.trim()
                ?.takeIf(String::isNotEmpty)
            ?: return null
        return data.topics
            .firstOrNull { it.id == topicId }
            ?.title
            ?.trim()
            ?.takeIf(String::isNotBlank)
    }
}
