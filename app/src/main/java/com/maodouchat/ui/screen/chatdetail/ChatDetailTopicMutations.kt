package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicMutationResult
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicStoreData
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.network.api.mapChatTopicError

internal fun ChatDetailTopicState.executeSaveTopic(
    title: String,
    iconEmoji: String,
): ChatTopicMutationResult {
    val target = editorTarget
    val now = currentTimeMs()
    val localValidation = if (target == null) {
        ChatTopicPolicy.createTopic(
            data = data,
            title = title,
            iconEmoji = iconEmoji,
            nowMs = now,
            idGenerator = ::nextTopicId,
        )
    } else {
        ChatTopicPolicy.updateTopic(
            data = data,
            topicId = target.id,
            title = title,
            iconEmoji = iconEmoji,
            nowMs = now,
        )
    }
    if (!localValidation.isSuccess) {
        editorError = localValidation.error
        return localValidation
    }
    if (isSyncedGroup) {
        if (!requireManageTopics(forEditor = true)) {
            return ChatTopicMutationResult(data, error = ChatTopicValidationError.FORBIDDEN)
        }
        val assignId = pendingAssignMessageId
        val cleanTitle = localValidation.topic?.title.orEmpty()
        val cleanIcon = localValidation.topic?.iconEmoji ?: ChatTopicPolicy.DEFAULT_ICON_EMOJI
        launchSyncedMutation(
            clearEditorError = true,
            onFailure = { error -> editorError = mapChatTopicError(error) },
            request = { gateway ->
                if (target == null) {
                    gateway.createTopic(cleanTitle, cleanIcon)
                } else {
                    gateway.updateTopic(
                        topicId = target.id,
                        title = cleanTitle,
                        iconEmoji = cleanIcon,
                    )
                }
            },
            onSuccess = { savedTopic, gateway, expectedUserId ->
                var nextData = mergeTopic(data, savedTopic)
                if (target == null && !assignId.isNullOrBlank()) {
                    val shouldCommit = gateway.assignMessage(assignId, savedTopic.id).fold(
                        onSuccess = { updatedAtMs ->
                            if (!isSessionStillActive(expectedUserId)) return@fold false
                            nextData = ChatTopicPolicy.assignMessage(
                                data = nextData,
                                messageId = assignId,
                                topicId = savedTopic.id,
                                nowMs = updatedAtMs.takeIf { it > 0L } ?: currentTimeMs(),
                            )
                            true
                        },
                        onFailure = { error ->
                            if (isSessionStillActive(expectedUserId)) {
                                actionError = mapChatTopicError(error)
                            }
                            true
                        },
                    )
                    if (!shouldCommit) return@launchSyncedMutation
                }
                commit(nextData)
                dismissEditor()
            },
        )
        return localValidation
    }
    var nextData = localValidation.data
    val assignId = pendingAssignMessageId
    val createdTopicId = localValidation.topic?.id
    if (target == null && !assignId.isNullOrBlank() && !createdTopicId.isNullOrBlank()) {
        nextData = ChatTopicPolicy.assignMessage(
            data = nextData,
            messageId = assignId,
            topicId = createdTopicId,
            nowMs = now,
        )
    }
    commit(nextData)
    dismissEditor()
    return localValidation.copy(data = nextData)
}

internal fun ChatDetailTopicState.executeTogglePinned(topicId: String) {
    if (isSyncedGroup) {
        if (!requireManageTopics()) return
        val existing = data.topics.firstOrNull { it.id == topicId } ?: return
        launchSyncedTopicUpdate(topicId = topicId, isPinned = !existing.isPinned)
        return
    }
    applyLocalMutation(ChatTopicPolicy.togglePinned(data, topicId, currentTimeMs()))
}

internal fun ChatDetailTopicState.executeToggleClosed(topicId: String) {
    if (isSyncedGroup) {
        if (!requireManageTopics()) return
        val existing = data.topics.firstOrNull { it.id == topicId } ?: return
        launchSyncedTopicUpdate(topicId = topicId, isClosed = !existing.isClosed)
        return
    }
    applyLocalMutation(ChatTopicPolicy.toggleClosed(data, topicId, currentTimeMs()))
}

internal fun ChatDetailTopicState.executeDeleteTopic(topicId: String) {
    if (isSyncedGroup) {
        if (!requireManageTopics()) return
        launchSyncedMutation(
            request = { gateway -> gateway.deleteTopic(topicId) },
            onSuccess = { _, _, _ ->
                val nextData = ChatTopicPolicy.deleteTopic(data, topicId)
                clearActiveTopicIfMatches(topicId)
                commit(nextData)
            },
        )
        return
    }
    val nextData = ChatTopicPolicy.deleteTopic(data, topicId)
    clearActiveTopicIfMatches(topicId)
    commit(nextData)
}

internal fun ChatDetailTopicState.executeAssignMessage(messageId: String, topicId: String?) {
    if (isSyncedGroup) {
        launchSyncedMutation(
            request = { gateway -> gateway.assignMessage(messageId, topicId) },
            onSuccess = { updatedAtMs, _, _ ->
                val nextData = ChatTopicPolicy.assignMessage(
                    data = data,
                    messageId = messageId,
                    topicId = topicId,
                    nowMs = updatedAtMs.takeIf { it > 0L } ?: currentTimeMs(),
                )
                commit(nextData)
                messageForTopicPicker = null
            },
        )
        return
    }
    val nextData = ChatTopicPolicy.assignMessage(data, messageId, topicId, currentTimeMs())
    commit(nextData)
    messageForTopicPicker = null
}

private fun ChatDetailTopicState.applyLocalMutation(result: ChatTopicMutationResult) {
    if (result.isSuccess) {
        commit(result.data)
    }
}

private fun ChatDetailTopicState.launchSyncedTopicUpdate(
    topicId: String,
    isPinned: Boolean? = null,
    isClosed: Boolean? = null,
) {
    launchSyncedMutation(
        request = { gateway ->
            gateway.updateTopic(
                topicId = topicId,
                isPinned = isPinned,
                isClosed = isClosed,
            )
        },
        onSuccess = { updatedTopic, _, _ ->
            commit(mergeTopic(data, updatedTopic))
        },
    )
}

private fun mergeTopic(current: ChatTopicStoreData, topic: ChatTopic): ChatTopicStoreData {
    val updatedTopics = if (current.topics.any { it.id == topic.id }) {
        current.topics.map { if (it.id == topic.id) topic else it }
    } else {
        current.topics + topic
    }
    return ChatTopicPolicy.normalizeData(current.copy(topics = updatedTopics))
}
