package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.conversation.conversationLocalCleanupSession
import com.maodouchat.core.realtime.AccountScopedRealtimeConnectionManager
import com.maodouchat.data.local.entity.ChatDraftEntity
import com.maodouchat.data.repository.ChatNetworkRepository
import com.maodouchat.data.repository.UserNetworkRepository
import com.maodouchat.domain.conversation.ChatDetailLoadCoordinator
import com.maodouchat.domain.conversation.ChatMessageObservationController
import com.maodouchat.domain.conversation.ChatReadReceiptCoordinator
import com.maodouchat.domain.groups.toDomainChat
import com.maodouchat.domain.messaging.ChatGroupRevisionHandler
import com.maodouchat.domain.messaging.ChatMessageLoadingController
import com.maodouchat.domain.messaging.ChatMessageStatusObservationController
import com.maodouchat.domain.messaging.ChatOutgoingHydrationController
import com.maodouchat.domain.messaging.ChatRealtimeController
import com.maodouchat.domain.messaging.ChatRealtimeText
import com.maodouchat.domain.messaging.ChatSessionTeardownController
import com.maodouchat.domain.messaging.ChatVoicePlaybackReporter
import com.maodouchat.domain.messaging.UserPresenceSnapshot
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.WebSocketTransport
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.session.CurrentSession
import com.maodouchat.session.SessionContexts
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.util.VoicePlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update

internal class ChatDetailSessionDeps(
    application: Application,
    host: ChatDetailViewModel,
    core: ChatDetailCoreDeps,
    messaging: ChatDetailMessagingDeps,
    conversation: ChatDetailConversationDeps,
    groupSecurity: ChatDetailGroupSecurityDeps,
) {
    internal val readReceiptCoordinator = ChatReadReceiptCoordinator(
        scope = host.viewModelScope,
        dao = ChatDetailDataAccess.readReceiptSource(),
        currentUserId = { host.currentUserId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        receiptsEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.READ_RECEIPTS) },
        errorMessage = { error -> userFacingErrorCopy(error, host.text(R.string.chat_read_details_failed)) },
    )

    internal val realtimeController = ChatRealtimeController(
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
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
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
            core.chatRepo.getChatById(targetChatId)?.let { local ->
                core.chatRepo.cacheChats(listOf(local.copy(disappearingMessageSeconds = seconds)))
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
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val voicePlaybackReporter = ChatVoicePlaybackReporter(
        scope = host.viewModelScope,
        currentUserId = { host.currentUserId },
        currentState = host._uiState::value,
        activeChatId = { host.activeChatId },
        chatId = { host.chatId },
        playingMessageIds = VoicePlayer.state
            .filter { it.isPlaying && it.messageId != null }
            .mapNotNull { it.messageId },
        sessionMayContinue = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        privacyCapabilities = { chatId -> SecretChatCapabilities.forChatOrNull(chatId) },
        enqueuePlayReceipt = { conversationId, messageId, groupRevision ->
            ChatDetailAccess.messagingOutbox.enqueuePlayReceipt(
                conversationId = conversationId,
                messageId = messageId,
                groupRevision = groupRevision,
            )
        },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val messageObservationController = ChatMessageObservationController(
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        chatId = host.chatId,
        observeLocalMessages = core.messageRepo::getMessagesByChatId,
        mutationEvents = ChatDetailAccess.messagingMutationEvents.events,
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        timelineStateController = core.timelineStateController,
        mutationCoordinator = messaging.conversationMessageMutationCoordinator,
        updateState = { transform -> host._uiState.update(transform) },
        projectMessageMutation = host::projectMessageMutation,
        // 只读镜像：outbox.lastErrorCode = DEVICE_COVERAGE_MISMATCH 的行 → 气泡「等待对方设备」提示。
        // outbox 行仍由协调器按 15 分钟长退避自动重试，这里不触发任何发送动作。
        // 它是 UI 状态源，不参与消息状态机。
        observeWaitingDeviceMessageIds = ChatDetailDataAccess::observeWaitingDeviceMessageIds,
    )

    internal val messageStatusObservationController = ChatMessageStatusObservationController(
        uiState = host._uiState,
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        chatId = host.chatId,
        updateState = { transform -> host._uiState.update(transform) },
        getLastMessagesSeen = { core.readReceiptBookkeeping.lastMessagesSeen },
        setLastMessagesSeen = { core.readReceiptBookkeeping.lastMessagesSeen = it },
        readSeenMessages = core.readReceiptBookkeeping.readSeenMessages,
        pendingReadReceipts = ChatDetailDataAccess.pendingReadReceiptStore(),
        setPendingReadWatermarkMessageId = { core.readReceiptBookkeeping.pendingReadWatermarkMessageId = it },
        getMarkReadJob = { core.readReceiptBookkeeping.markReadJob },
        setMarkReadJob = { core.readReceiptBookkeeping.markReadJob = it },
        armSecretDisappearing = host::armSecretDisappearing,
        currentActiveChatId = ChatDetailAccess::activeChatId,
        markIncomingReadThrough = ChatDetailDataAccess::markIncomingReadThrough,
        markAllRead = ChatDetailDataAccess::markAllRead,
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        enqueueReadReceipt = core.enqueueReadReceipt,
        emitChatRead = ChatDetailAccess::emitChatRead,
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val groupRevisionHandler: ChatGroupRevisionHandler = ChatGroupRevisionHandler(
        ownerUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message -> host.text(chatGroupRevisionTextResId(message)) },
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        cleanupSessionFor = { ownerUserId -> conversationLocalCleanupSession(ownerUserId) },
        ioDispatcher = Dispatchers.IO,
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
        conversationLocalStateCoordinator = conversation.conversationLocalStateCoordinator,
        clearRemoteTyping = realtimeController::clearRemoteTyping,
        semanticSearchGate = core.aiBookkeeping.semanticSearchGate,
        aiRewriteGate = core.aiBookkeeping.aiRewriteGate,
        aiReplyGate = core.aiBookkeeping.aiReplyGate,
        groupAiGate = core.aiBookkeeping.groupAiGate,
        manualSummaryGate = core.aiBookkeeping.manualSummaryGate,
        semanticSearchJob = { core.aiBookkeeping.semanticSearchJob },
        aiRewriteStreamJob = { core.aiBookkeeping.aiRewriteStreamJob },
        aiReplyStreamJob = { core.aiBookkeeping.aiReplyStreamJob },
        groupAiJob = { core.aiBookkeeping.groupAiJob },
        manualSummaryJob = { core.aiBookkeeping.manualSummaryJob },
        unreadSummaryJob = { core.aiBookkeeping.unreadSummaryJob },
        aiOperationJobs = core.aiBookkeeping.aiOperationJobs,
        aiAutoRetryJobs = core.aiBookkeeping.aiAutoRetryJobs,
        aiAutoRetryAt = core.aiBookkeeping.aiAutoRetryAt,
        groupMessagingCoordinator = core.groupMessagingCoordinator,
        reloadChat = host::loadChat,
        refreshMyMemberRole = host::refreshMyMemberRole,
    )

    internal val messageLoadingController = ChatMessageLoadingController(
        uiState = host._uiState,
        scope = host.viewModelScope,
        chatId = host.chatId,
        getActiveChatId = { host.activeChatId },
        getCurrentUserId = { host.currentUserId },
        getChatById = core.chatRepo::getChatById,
        cacheChats = core.chatRepo::cacheChats,
        fetchChatById = { token, id -> ChatNetworkRepository().chats(token).getOrNull()?.find { it.id == id }?.toDomainChat() },
        getRecentMessages = core.messageRepo::getRecentMessages,
        getOlderMessages = core.messageRepo::getOlderMessages,
        getLatestIncomingMessage = core.messageRepo::getLatestIncomingMessage,
        chatUnreadCount = ChatDetailDataAccess::chatUnreadCount,
        groupLifecycleService = groupSecurity.groupLifecycleService,
        planChatLoad = ChatDetailLoadCoordinator::planChatLoad,
        planLoadFailure = ChatDetailLoadCoordinator::planLoadFailure,
        presentMembers = core.groupSecurityStateController::presentMembers,
        initialHistoryLoaded = core.timelineStateController::initialHistoryLoaded,
        refreshPinnedMessages = conversation.pinStarController::refreshPinnedMessages,
        cipherController = groupSecurity.sessionCipherController,
        loadGroupCandidates = groupSecurity.botGroupActionController::loadGroupCandidates,
        refreshBotCommands = groupSecurity.botGroupActionController::refreshBotCommands,
        refreshBlockState = groupSecurity.moderationController::refreshBlockState,
        scheduledMessageController = conversation.scheduledMessageController,
        refreshIdentitySafetyState = groupSecurity.identityVerificationController::refreshIdentitySafetyState,
        groupMessagingCoordinator = core.groupMessagingCoordinator,
        prefetchRecentGroupCounts = readReceiptCoordinator::prefetchRecentGroupCounts,
        text = { message, args -> host.text(chatMessageLoadingTextResId(message), *args) },
        quantityText = { message, quantity, args -> host.quantityText(chatMessageLoadingTextResId(message), quantity, *args) },
        withLocalNickname = host::withLocalNickname,
        requestMediaAttachment = host::requestMediaAttachment,
        maybeGenerateUnreadSummary = host::maybeGenerateUnreadSummary,
        armSecretDisappearing = host::armSecretDisappearing,
        showNewDeviceHistoryBanner = host::maybeShowNewDeviceHistoryBanner,
        isLocalUriReadable = { uri -> MediaCache.isReadableLocalUri(application, uri) },
        enqueueReadReceipt = core.enqueueReadReceipt,
        emitChatRead = ChatDetailAccess::emitChatRead,
        currentToken = { CurrentSession.snapshot().token.orEmpty() },
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
    )

    internal val outgoingHydrationController = ChatOutgoingHydrationController(
        uiState = host._uiState,
        cipherController = groupSecurity.sessionCipherController,
        setActiveChatId = { host.activeChatId = it },
        currentUserId = { host.currentUserId },
        getUserById = core.userRepo::getUserById,
        session = { CurrentSession.snapshot() },
        sessionGeneration = ChatDetailAccess::currentSessionGeneration,
        purgeInProgress = SecureSessionManager::isPurgeInProgress,
        text = { message, args -> host.text(chatOutgoingHydrationTextResId(message), *args) },
        quantityText = { message, quantity, args -> host.quantityText(chatOutgoingHydrationTextResId(message), quantity, *args) },
    )

    internal val sessionTeardownController = ChatSessionTeardownController(
        uiState = host._uiState,
        scope = ChatDetailAccess.applicationScope,
        draftsFeatureEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CHAT_DRAFTS) },
        cancelRecording = { core.voiceRecorder.cancelRecording() },
        stopVoicePlayback = { VoicePlayer.stop() },
        clearRealtime = realtimeController::clear,
        cipherController = groupSecurity.sessionCipherController,
        getActiveChatId = { host.activeChatId },
        stopLiveLocationSharing = host::stopLiveLocationSharing,
        stopRecordingMeter = host::stopRecordingMeter,
        cancelAiAutoRetryJobs = {
            core.aiBookkeeping.aiAutoRetryJobs.values.forEach { it.cancel() }
            core.aiBookkeeping.aiAutoRetryJobs.clear()
            core.aiBookkeeping.aiAutoRetryAt.clear()
        },
        cancelDraftSaveJob = {
            core.draftBookkeeping.draftSaveJob?.cancel()
            core.draftBookkeeping.draftSaveJob = null
        },
        clearReadSeen = { core.readReceiptBookkeeping.readSeenMessages.clearAll() },
        takePendingReadWatermark = {
            core.readReceiptBookkeeping.pendingReadWatermarkMessageId.also {
                core.readReceiptBookkeeping.pendingReadWatermarkMessageId = null
            }
        },
        cancelMarkReadJob = {
            core.readReceiptBookkeeping.markReadJob?.cancel()
            core.readReceiptBookkeeping.markReadJob = null
        },
        persistDraft = { ownerUserId, chatId, text ->
            if (text.isBlank()) {
                core.chatDraftDao.delete(ownerUserId, chatId)
            } else {
                core.chatDraftDao.upsert(
                    ChatDraftEntity(ownerUserId = ownerUserId, chatId = chatId, text = text, updatedAt = System.currentTimeMillis()),
                )
            }
        },
        ownerUserId = { CurrentSession.ownerUserId() },
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        sessionToken = { CurrentSession.snapshot().token },
        sessionUserId = { CurrentSession.snapshot().userId },
        enqueueReadReceipt = core.enqueueReadReceipt,
        clearPendingReadReceipt = { owner, chatId, watermark ->
            ChatDetailDataAccess.pendingReadReceiptStore().clear(owner, chatId, watermark)
        },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )
}
