package com.maodouchat.server.repository

import com.maodouchat.server.messaging.v2.MessagingV2Repository
import com.maodouchat.server.model.MessageResponse

/** Dedicated plaintext store for server-authored bot messages. */
class ServiceMessageRepository(
    internal val messagingV2Repository: MessagingV2Repository = MessagingV2Repository(),
)

data class ServiceMessageMetadata(
    val messageId: String,
    val chatId: String,
    val senderId: String,
    val serviceMessage: MessageResponse?,
)

sealed class PublishResult {
}

/** Channel publishing is owner/admin-only; mapped to 403 + CHANNEL_READ_ONLY by StatusPages. */
class ChannelPublishForbiddenException : RuntimeException("channel publish requires owner/admin")

internal const val MAX_CONTENT_LENGTH = 8_000
internal val NON_STORABLE_TYPES = setOf("SK_DIST", "REVOKED")
