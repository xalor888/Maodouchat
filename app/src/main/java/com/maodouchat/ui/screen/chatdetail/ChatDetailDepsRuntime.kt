package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.crypto.ChatDetailDecryptStatus
import com.maodouchat.core.model.DecryptTexts
import com.maodouchat.core.model.truncatedSenderId
import com.maodouchat.core.realtime.AccountScopedRealtimeConnectionManager
import com.maodouchat.data.repository.UserNetworkRepository
import com.maodouchat.domain.conversation.ChatCaptureAlertController
import com.maodouchat.domain.conversation.ChatGroupCallController
import com.maodouchat.domain.conversation.ChatJumpController
import com.maodouchat.domain.conversation.ChatMessageObservationController
import com.maodouchat.domain.conversation.ChatSettingToggleController
import com.maodouchat.domain.messaging.ChatMessageStatusObservationController
import com.maodouchat.domain.messaging.ChatRealtimeController
import com.maodouchat.domain.messaging.ChatRealtimeText
import com.maodouchat.domain.messaging.ChatVoicePlaybackReporter
import com.maodouchat.domain.messaging.UserPresenceSnapshot
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.WebSocketTransport
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import com.maodouchat.session.SessionContexts
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.util.VoicePlayer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update

internal class ChatDetailDepsRuntime(
    private val deps: ChatDetailDeps,
) {
    val realtimeController: ChatRealtimeController by lazy {
        with(deps) {
            ChatRealtimeController(
                sessionContextProvider = SessionContexts.provider(application),
                scope = host.viewModelScope,
                realtime = AccountScopedRealtimeConnectionManager(
                    sessionContextProvider = SessionContexts.provider(application),
                    transport = WebSocketTransport,
                    scope = host.viewModelScope,
                ),
                ownerUserId = { host.currentUserId },
                token = { host.token },
                activeChatId = { host.activeChatId },
                sessionActive = { ownerUserId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
                },
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                wsUrl = { ApiConfig.WS_URL },
                presenceEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.PRESENCE) },
                secretPresenceBlocked = { RuntimeFlags.isEnabled(application, RuntimeFlags.SECRET_PRESENCE_BLOCK) },
                typingIndicatorsEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.TYPING_INDICATORS) },
                secretTypingBlocked = { RuntimeFlags.isEnabled(application, RuntimeFlags.SECRET_TYPING_BLOCK) },
                purgeInProgress = SecureSessionManager::isPurgeInProgress,
                fetchUserPresence = { liveToken, contactId ->
                    UserNetworkRepository().user(liveToken, contactId).map {
                        UserPresenceSnapshot(it.isOnline, it.lastSeen, it.lastSeenBucket)
                    }
                },
                persistDisappearingMessages = { targetChatId, seconds ->
                    chatRepo.getChatById(targetChatId)?.let { local ->
                        chatRepo.cacheChats(listOf(local.copy(disappearingMessageSeconds = seconds)))
                    }
                },
                applyRealtimeVisibility = { event ->
                    ChatDetailDataAccess.applyRealtimeVisibility(
                        userId = event.userId,
                        isOnline = event.isOnline,
                        onlineRevoked = event.onlineRevoked,
                        statusRevoked = event.statusRevoked,
                        updatedAt = System.currentTimeMillis(),
                    )
                },
                onGroupRevisionChanged = host::handleGroupRevisionChanged,
                text = { key: ChatRealtimeText -> host.text(chatRealtimeTextResId(key)) },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }

    val voicePlaybackReporter: ChatVoicePlaybackReporter by lazy {
        with(deps) {
            ChatVoicePlaybackReporter(
                scope = host.viewModelScope,
                currentUserId = { host.currentUserId },
                currentState = host._uiState::value,
                activeChatId = { host.activeChatId },
                chatId = { host.chatId },
                playingMessageIds = VoicePlayer.state
                    .filter { it.isPlaying && it.messageId != null }
                    .mapNotNull { it.messageId },
                sessionMayContinue = { ownerUserId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
                },
                privacyCapabilities = { chatId -> SecretChatCapabilities.forChatOrNull(chatId) },
                enqueuePlayReceipt = { conversationId, messageId, groupRevision ->
                    ChatDetailAccess.messagingOutbox.enqueuePlayReceipt(
                        conversationId = conversationId,
                        messageId = messageId,
                        groupRevision = groupRevision,
                    )
                },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }

    val chatSettingToggleController: ChatSettingToggleController by lazy {
        with(deps) {
            ChatSettingToggleController(
                scope = host.viewModelScope,
                chatPinEnabled = {
                    RuntimeFlags.isEnabled(host.getApplication<android.app.Application>(), RuntimeFlags.CHAT_PIN)
                },
                sessionActive = { ownerUserId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
                },
                liveToken = { CurrentSession.snapshot().token.orEmpty() },
                chatSettingsGateway = ChatSettingsNetworkGateway(),
                ownerUserId = { host.currentUserId },
                token = { host.token },
                chatId = { host.chatId },
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                featureDisabledText = { host.text(R.string.feature_disabled_by_admin) },
            )
        }
    }

    val chatJumpController: ChatJumpController by lazy {
        with(deps) {
            ChatJumpController(
                scope = host.viewModelScope,
                ownerUserId = { host.currentUserId },
                activeChatId = { host.activeChatId },
                chatId = { host.chatId },
                updateState = { transform -> host._uiState.update(transform) },
                text = { message -> host.text(chatJumpMessageResId(message)) },
                sessionActive = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
                getFirstMessageAtOrAfter = { targetChatId, dayStart ->
                    messageRepo.getFirstMessageAtOrAfter(targetChatId, dayStart)?.id
                },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
                searchSelectionStateController = searchSelectionStateController,
            )
        }
    }

    val chatCaptureAlertController: ChatCaptureAlertController by lazy {
        with(deps) {
            ChatCaptureAlertController(
                activeChatId = { host.activeChatId },
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                sendInlineContent = host::sendInlineContent,
                getLastPeerNotifyAt = { lastCapturePeerNotifyAt },
                setLastPeerNotifyAt = { lastCapturePeerNotifyAt = it },
                captureAlertEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.CAPTURE_ALERT) },
                currentUserLabel = {
                    CurrentSession.snapshot().userId?.let { truncatedSenderId(it) } ?: "me"
                },
            )
        }
    }

    val messageObservationController: ChatMessageObservationController by lazy {
        with(deps) {
            ChatMessageObservationController(
                scope = host.viewModelScope,
                ownerUserId = { host.currentUserId },
                activeChatId = { host.activeChatId },
                chatId = host.chatId,
                observeLocalMessages = messageRepo::getMessagesByChatId,
                mutationEvents = ChatDetailAccess.messagingMutationEvents.events,
                sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
                timelineStateController = timelineStateController,
                mutationCoordinator = conversationMessageMutationCoordinator,
                updateState = { transform -> host._uiState.update(transform) },
                projectMessageMutation = host::projectMessageMutation,
                observeWaitingDeviceMessageIds = ChatDetailDataAccess::observeWaitingDeviceMessageIds,
            )
        }
    }

    val messageStatusObservationController: ChatMessageStatusObservationController by lazy {
        with(deps) {
            ChatMessageStatusObservationController(
                uiState = host._uiState,
                scope = host.viewModelScope,
                ownerUserId = { host.currentUserId },
                activeChatId = { host.activeChatId },
                chatId = host.chatId,
                updateState = { transform -> host._uiState.update(transform) },
                getLastMessagesSeen = { readReceiptBookkeeping.lastMessagesSeen },
                setLastMessagesSeen = { readReceiptBookkeeping.lastMessagesSeen = it },
                readSeenMessages = readReceiptBookkeeping.readSeenMessages,
                pendingReadReceipts = ChatDetailDataAccess.pendingReadReceiptStore(),
                setPendingReadWatermarkMessageId = { readReceiptBookkeeping.pendingReadWatermarkMessageId = it },
                getMarkReadJob = { readReceiptBookkeeping.markReadJob },
                setMarkReadJob = { readReceiptBookkeeping.markReadJob = it },
                armSecretDisappearing = host::armSecretDisappearing,
                currentActiveChatId = ChatDetailAccess::activeChatId,
                markIncomingReadThrough = ChatDetailDataAccess::markIncomingReadThrough,
                markAllRead = ChatDetailDataAccess::markAllRead,
                sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
                enqueueReadReceipt = enqueueReadReceipt,
                emitChatRead = ChatDetailAccess::emitChatRead,
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }

    val groupCallController: ChatGroupCallController by lazy {
        with(deps) {
            ChatGroupCallController(
                uiState = host._uiState,
                currentUserId = { host.currentUserId },
                callsEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CALLS) },
                videoCallEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.VIDEO_CALL) },
                voiceCallEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.VOICE_CALL) },
                text = { message -> host.text(chatGroupCallMessageResId(message)) },
            )
        }
    }

    val decryptStatus: ChatDetailDecryptStatus by lazy {
        with(deps) {
            ChatDetailDecryptStatus(
                gate = signalProtocol,
                texts = DecryptTexts(
                    failed = host.text(R.string.chat_decrypt_failed),
                    pending = host.text(R.string.chat_decrypt_pending),
                    sessionMissing = host.text(R.string.chat_decrypt_session_missing),
                    identityChanged = host.text(R.string.chat_decrypt_identity_changed),
                    groupFailed = host.text(R.string.chat_decrypt_group_failed),
                    groupKeyMissing = host.text(R.string.chat_decrypt_group_key_missing),
                    groupIdentityChanged = host.text(R.string.chat_decrypt_group_identity_changed),
                    groupNewer = host.text(R.string.chat_decrypt_group_newer),
                    imageFailed = host.text(R.string.chat_decrypt_image_failed),
                    gifFailed = host.text(R.string.chat_decrypt_gif_failed),
                    stickerFailed = host.text(R.string.chat_decrypt_sticker_failed),
                    locationFailed = host.text(R.string.chat_decrypt_location_failed),
                    videoFailed = host.text(R.string.chat_decrypt_video_failed),
                    voiceFailed = host.text(R.string.chat_decrypt_voice_failed),
                    fileFailed = host.text(R.string.chat_decrypt_file_failed),
                ),
            )
        }
    }
}

internal val ChatDetailDeps.realtimeController: ChatRealtimeController
    get() = runtime.realtimeController

internal val ChatDetailDeps.voicePlaybackReporter: ChatVoicePlaybackReporter
    get() = runtime.voicePlaybackReporter

internal val ChatDetailDeps.chatSettingToggleController: ChatSettingToggleController
    get() = runtime.chatSettingToggleController

internal val ChatDetailDeps.chatJumpController: ChatJumpController
    get() = runtime.chatJumpController

internal val ChatDetailDeps.chatCaptureAlertController: ChatCaptureAlertController
    get() = runtime.chatCaptureAlertController

internal val ChatDetailDeps.messageObservationController: ChatMessageObservationController
    get() = runtime.messageObservationController

internal val ChatDetailDeps.messageStatusObservationController: ChatMessageStatusObservationController
    get() = runtime.messageStatusObservationController

internal val ChatDetailDeps.groupCallController: ChatGroupCallController
    get() = runtime.groupCallController

internal val ChatDetailDeps.decryptStatus: ChatDetailDecryptStatus
    get() = runtime.decryptStatus
