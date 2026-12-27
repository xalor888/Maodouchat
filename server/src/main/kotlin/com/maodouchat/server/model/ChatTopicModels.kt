package com.maodouchat.server.model

import kotlinx.serialization.Serializable

@Serializable
data class ChatTopicDto(
    val id: String,
    val chatId: String,
    val title: String,
    val iconEmoji: String,
    val isPinned: Boolean,
    val isClosed: Boolean,
    val createdBy: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Serializable
data class ChatTopicAssignmentDto(
    val messageId: String,
    val topicId: String,
    val assignedBy: String,
    val assignedAtMs: Long,
    val senderUserId: String,
    val serverTimestampMs: Long,
)

@Serializable
data class ChatTopicReadStateDto(
    val topicId: String,
    val lastReadMessageId: String? = null,
    val lastReadTimestampMs: Long,
    val markedUnread: Boolean,
    val unreadCount: Int,
    val firstUnreadMessageId: String? = null,
    val updatedAtMs: Long,
)

@Serializable
data class ChatTopicsSnapshotResponse(
    val chatId: String,
    val topics: List<ChatTopicDto>,
    val assignments: List<ChatTopicAssignmentDto>,
    val readStates: List<ChatTopicReadStateDto>,
    val canManageTopics: Boolean,
    val canAssignOwnMessages: Boolean,
    val serverTimeMs: Long,
)

@Serializable
data class CreateChatTopicRequest(
    val title: String = "",
    val iconEmoji: String = "💬",
)

@Serializable
data class UpdateChatTopicRequest(
    val title: String? = null,
    val iconEmoji: String? = null,
    val isPinned: Boolean? = null,
    val isClosed: Boolean? = null,
)

@Serializable
data class DeleteChatTopicResponse(
    val ok: Boolean,
    val chatId: String,
    val topicId: String,
    val deleted: Boolean,
)

@Serializable
data class AssignMessageTopicRequest(
    val topicId: String? = null,
)

@Serializable
data class MessageTopicAssignmentResponse(
    val ok: Boolean,
    val chatId: String,
    val messageId: String,
    val topicId: String? = null,
    val updatedAtMs: Long,
)

@Serializable
data class UpdateTopicReadStateRequest(
    val lastReadMessageId: String? = null,
    val markedUnread: Boolean = false,
)

@Serializable
data class ChatTopicReadStateResponse(
    val ok: Boolean,
    val chatId: String,
    val readState: ChatTopicReadStateDto,
    val changed: Boolean,
)

@Serializable
data class ChatTopicsReadAllResponse(
    val ok: Boolean,
    val chatId: String,
    val readStates: List<ChatTopicReadStateDto>,
    val changedCount: Int,
)
