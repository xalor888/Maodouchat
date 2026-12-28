package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.core.crypto.DecryptHistoryPolicy
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.notification.MessageNotificationService
import com.maodouchat.notification.NotificationCenterAccess
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val DISAPPEARING_PURGE_INTERVAL_MS: Long = 30_000L

internal fun ChatDetailViewModel.initializeChatDetailSession(
    savedStateHandle: SavedStateHandle,
    navigationMessageId: String?,
    navigationTopicId: String?,
) {
    applyInitialSessionState(navigationMessageId, navigationTopicId)
    viewModelScope.launch {
        observeNavigationTargets(savedStateHandle, navigationMessageId, navigationTopicId)
    }
    if (chatId.isBlank()) {
        _uiState.update {
            it.copy(isLoading = false, groupEncryptionWarning = text(R.string.chat_invalid_conversation))
        }
        return
    }
    bootstrapActiveConversation()
}

internal fun ChatDetailViewModel.applyInitialSessionState(
    navigationMessageId: String?,
    navigationTopicId: String?,
) {
    _uiState.update {
        it.copy(
            currentUserId = currentUserId,
            currentDeviceId = signalProtocol.getDeviceId(),
            currentIdentityFingerprint = signalProtocol.getLocalIdentityFingerprint(),
            navigationTargetMessageId = navigationMessageId,
            navigationTargetTopicId = navigationTopicId,
        )
    }
}

internal fun applyNavigationTargetUpdate(
    state: ChatDetailUiState,
    nextMessageId: String?,
    nextTopicId: String?,
): ChatDetailUiState {
    if (nextMessageId == null && nextTopicId == null) return state
    return state.copy(
        navigationTargetMessageId = nextMessageId ?: state.navigationTargetMessageId,
        navigationTargetTopicId = nextTopicId ?: state.navigationTargetTopicId,
    )
}

internal suspend fun ChatDetailViewModel.observeNavigationTargets(
    savedStateHandle: SavedStateHandle,
    initialMessageId: String?,
    initialTopicId: String?,
) {
    var lastMessageId = initialMessageId
    var lastTopicId = initialTopicId
    combine(
        savedStateHandle.getStateFlow("messageId", initialMessageId),
        savedStateHandle.getStateFlow("topicId", initialTopicId),
    ) { rawMessageId, rawTopicId ->
        rawMessageId?.takeIf(String::isNotBlank) to rawTopicId?.takeIf(String::isNotBlank)
    }.collect { (nextMessageId, nextTopicId) ->
        if (nextMessageId == lastMessageId && nextTopicId == lastTopicId) return@collect
        lastMessageId = nextMessageId
        lastTopicId = nextTopicId
        if (nextMessageId != null || nextTopicId != null) {
            _uiState.update { state -> applyNavigationTargetUpdate(state, nextMessageId, nextTopicId) }
        }
    }
}

internal fun ChatDetailViewModel.bootstrapActiveConversation() {
    occupySessionCipher(chatId)
    viewModelScope.launch(Dispatchers.IO) {
        deps.sessionCipherController.pinSessionCipherPeerFromCache(chatId)
    }
    ChatDetailAccess.markActiveChatOpened(System.currentTimeMillis())
    try {
        MessageNotificationService.cancelMessage(getApplication(), chatId)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
    try {
        NotificationCenterAccess.repository.markChatMessagesRead(chatId)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
    restoreDraft()
    refreshChatLockState()
    refreshSecretChatState()
    loadChat()
    observeLocalMessages()
    observeReplyCounts()
    observePluginBadges()
    observeWatermarkBadges()
    deps.messageObservationController.observeAuthoritativeMessageMutations()
    deps.realtimeController.start()
    deps.messageStatusObservationController.observeMessageStatus()
    deps.readReceiptCoordinator.observe(activeChatId.ifBlank { chatId })
    deps.voicePlaybackReporter.observeVoicePlayback()
    deps.attachmentObservationController.observeAttachmentTransfers()
    deps.attachmentObservationController.observeAttachmentFinalizedEvents()
    deps.aiOperationsController.observeAiOperations()
    loadAiSettings()
    viewModelScope.launch {
        runDisappearingPurgeLoop()
    }
}

internal fun shouldRunDisappearingPurgeTick(
    ownerUserId: String,
    sessionMayContinue: Boolean,
    token: String?,
    disappearingMessageSeconds: Int,
): Boolean {
    if (ownerUserId.isBlank() || !sessionMayContinue) return false
    if (token.isNullOrBlank()) return false
    return disappearingMessageSeconds > 0
}

internal suspend fun ChatDetailViewModel.runDisappearingPurgeLoop(
    intervalMs: Long = DISAPPEARING_PURGE_INTERVAL_MS,
    sessionMayContinue: (String) -> Boolean = { ownerUserId ->
        BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
    },
    tokenProvider: () -> String? = { CurrentSession.snapshot().token },
    onPurge: suspend () -> Unit = { purgeExpiredLocalMessages() },
) {
    while (currentCoroutineContext().isActive) {
        delay(intervalMs)
        val purgeOwnerUserId = currentUserId
        if (
            shouldRunDisappearingPurgeTick(
                ownerUserId = purgeOwnerUserId,
                sessionMayContinue = purgeOwnerUserId.isNotBlank() && sessionMayContinue(purgeOwnerUserId),
                token = tokenProvider(),
                disappearingMessageSeconds = _uiState.value.disappearingMessageSeconds,
            )
        ) {
            onPurge()
        }
    }
}

internal fun ChatDetailViewModel.maybeShowNewDeviceHistoryBanner(messages: List<Message>) {
    if (!DecryptHistoryPolicy.newDeviceHistoryCannotDecrypt(signalProtocol.wasIdentityRestoredFromStore())) {
        return
    }
    if (messages.none { isSyncDecryptFailurePlaceholder(it) }) return
    if (!_uiState.value.groupEncryptionWarning.isNullOrBlank()) return
    _uiState.update { it.copy(groupEncryptionWarning = text(R.string.chat_decrypt_new_device)) }
}
