package com.maodouchat.server.repository

import com.maodouchat.server.model.ChatTopicDto
import com.maodouchat.server.model.ChatTopicReadStateDto
import com.maodouchat.server.model.ChatTopicsSnapshotResponse

sealed interface ChatTopicError {
    data object ChatNotFound : ChatTopicError
    data object NotGroup : ChatTopicError
    data object Forbidden : ChatTopicError
    data object Muted : ChatTopicError
    data object TopicClosed : ChatTopicError
    data object BlankTitle : ChatTopicError
    data object TitleTooLong : ChatTopicError
    data object DuplicateTitle : ChatTopicError
    data object LimitReached : ChatTopicError
    data object AssignmentLimitReached : ChatTopicError
    data object NotFound : ChatTopicError
    data object MessageNotFound : ChatTopicError
}

sealed interface ChatTopicListResult {
    data class Loaded(val snapshot: ChatTopicsSnapshotResponse) : ChatTopicListResult
    data class Failed(val error: ChatTopicError) : ChatTopicListResult
}

sealed interface ChatTopicMutateResult {
    data class Saved(
        val topic: ChatTopicDto,
        val recipientUserIds: List<String>,
    ) : ChatTopicMutateResult

    data class Failed(val error: ChatTopicError) : ChatTopicMutateResult
}

sealed interface ChatTopicDeleteResult {
    data class Deleted(
        val chatId: String,
        val topicId: String,
        val deleted: Boolean,
        val recipientUserIds: List<String>,
    ) : ChatTopicDeleteResult

    data class Failed(val error: ChatTopicError) : ChatTopicDeleteResult
}

sealed interface ChatTopicAssignResult {
    data class Updated(
        val chatId: String,
        val messageId: String,
        val topicId: String?,
        val updatedAtMs: Long,
        val changed: Boolean,
        val recipientUserIds: List<String>,
    ) : ChatTopicAssignResult

    data class Failed(val error: ChatTopicError) : ChatTopicAssignResult
}

sealed interface ChatTopicReadStateResult {
    data class Updated(
        val chatId: String,
        val readState: ChatTopicReadStateDto,
        val changed: Boolean,
    ) : ChatTopicReadStateResult

    data class Failed(val error: ChatTopicError) : ChatTopicReadStateResult
}

sealed interface ChatTopicReadAllResult {
    data class Updated(
        val chatId: String,
        val readStates: List<ChatTopicReadStateDto>,
        val changedCount: Int,
    ) : ChatTopicReadAllResult

    data class Failed(val error: ChatTopicError) : ChatTopicReadAllResult
}
