package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.endSend
import java.util.concurrent.atomic.AtomicBoolean

internal fun finishInFlightSend(
    state: ChatDetailUiState,
    decrementPending: Boolean,
    transform: (ChatDetailUiState) -> ChatDetailUiState = { it },
): ChatDetailUiState {
    val updated = transform(state)
    return if (decrementPending) updated.endSend() else updated
}

internal fun completeInFlightSendOnce(
    sendFinished: AtomicBoolean,
    updateState: ((ChatDetailUiState) -> ChatDetailUiState) -> Unit,
    transform: (ChatDetailUiState) -> ChatDetailUiState = { it },
) {
    val shouldDecrement = sendFinished.compareAndSet(false, true)
    updateState { state -> finishInFlightSend(state, shouldDecrement, transform) }
}

internal fun replaceMessage(messages: List<Message>, updated: Message): List<Message> =
    messages.map { msg -> if (msg.id == updated.id) updated else msg }

internal fun classifySendFailure(
    error: Throwable,
    sendFailureText: (SendFailureKind) -> String,
): String = sendFailureText(SendFailurePresenter.classify(error))
