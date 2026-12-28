package com.maodouchat.domain.conversation

/** Resolved tray/notification-center text for one incoming message. */
data class MessageNotificationContent(
    val title: String,
    val subtitle: String?,
    val body: String,
)

/**
 * Direct chats identify the peer as the title; group chats identify the group and keep the
 * sender as a subtitle/body prefix so a group notification never looks like a 1:1 message.
 */
object MessageNotificationContentPolicy {

    fun resolve(
        isGroup: Boolean,
        groupName: String?,
        senderName: String,
        fallbackGroupName: String,
        messageBody: String,
        topicName: String? = null,
    ): MessageNotificationContent {
        val sender = senderName.trim()
        if (!isGroup) {
            return MessageNotificationContent(
                title = sender,
                subtitle = null,
                body = messageBody,
            )
        }
        val baseTitle = groupName?.trim()?.takeIf(String::isNotBlank)
            ?: fallbackGroupName.trim()
        val topic = topicName?.trim()?.takeIf(String::isNotBlank)
        val title = if (topic == null) baseTitle else "$baseTitle · $topic"
        return MessageNotificationContent(
            title = title,
            subtitle = sender.takeIf(String::isNotBlank),
            body = if (sender.isBlank()) messageBody else "$sender: $messageBody",
        )
    }
}
