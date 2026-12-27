package com.maodouchat.domain.conversation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface ChatTopicSendEvent {
    val ownerUserId: String
    val chatId: String
    val messageId: String
    val topicId: String

    data class Assigned(
        override val ownerUserId: String,
        override val chatId: String,
        override val messageId: String,
        override val topicId: String,
        val updatedAtMs: Long,
    ) : ChatTopicSendEvent

    data class Failed(
        override val ownerUserId: String,
        override val chatId: String,
        override val messageId: String,
        override val topicId: String,
        val statusCode: Int?,
        val serverCode: String?,
    ) : ChatTopicSendEvent
}

class ChatTopicSendEventBus {
    private val mutableEvents = MutableSharedFlow<ChatTopicSendEvent>(extraBufferCapacity = 32)
    val events = mutableEvents.asSharedFlow()

    fun emit(event: ChatTopicSendEvent) {
        mutableEvents.tryEmit(event)
    }
}
