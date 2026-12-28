package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.data.local.entity.ChatDraftEntity
import com.maodouchat.data.repository.ChatNetworkRepository
import com.maodouchat.domain.conversation.ChatDetailLoadCoordinator
import com.maodouchat.domain.groups.toDomainChat
import com.maodouchat.domain.messaging.ChatMessageLoadingController
import com.maodouchat.domain.messaging.ChatOutgoingHydrationController
import com.maodouchat.domain.messaging.ChatSessionCipherController
import com.maodouchat.domain.messaging.ChatSessionTeardownController
import com.maodouchat.domain.messaging.IdentityVerificationController
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecureSessionManager
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update

internal class ChatDetailDepsSession(
    private val deps: ChatDetailDeps,
) {
    val identityVerificationController: IdentityVerificationController by lazy {
        with(deps) {
            IdentityVerificationController(
                scope = host.viewModelScope,
                resetDirectIdentityForGroup = groupSecurityStateController::resetDirectIdentityForGroup,
                uiState = host._uiState,
                text = { key -> host.text(identityVerificationTextResId(key)) },
                currentUserId = { host.currentUserId },
                sessionToken = { CurrentSession.snapshot().token },
                sessionMayContinue = { userId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = userId)
                },
                safetyCodeEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.SAFETY_CODE) },
                deviceVerifyEnabled = {
                    com.maodouchat.util.SecretDeviceVerifyPrefs.isEnabled(application)
                },
                markFingerprintVerified = { fp ->
                    com.maodouchat.util.SecretDeviceVerifyPrefs.markFingerprintVerified(application, fp)
                },
                getRemoteDeviceSafetyStates = signalProtocol::getRemoteDeviceSafetyStates,
                markIdentityVerified = signalProtocol::markIdentityVerified,
                ioDispatcher = Dispatchers.IO,
            )
        }
    }

    val sessionCipherController: ChatSessionCipherController by lazy {
        with(deps) {
            ChatSessionCipherController(
                initialChatId = host.chatId,
                getChatById = chatRepo::getChatById,
                acquireOccupancy = com.maodouchat.crypto.SessionCipherOccupancy::acquire,
                occupyOccupancy = { lease, chatId, peerId, updatePeer ->
                    com.maodouchat.crypto.SessionCipherOccupancy.occupy(
                        lease,
                        chatId,
                        peerId,
                        updatePeer,
                    )
                },
                releaseOccupancy = { lease ->
                    com.maodouchat.crypto.SessionCipherOccupancy.release(lease)
                },
                currentUserId = { host.currentUserId },
            )
        }
    }

    val messageLoadingController: ChatMessageLoadingController by lazy {
        with(deps) {
            ChatMessageLoadingController(
                uiState = host._uiState,
                scope = host.viewModelScope,
                chatId = host.chatId,
                getActiveChatId = { host.activeChatId },
                getCurrentUserId = { host.currentUserId },
                getChatById = chatRepo::getChatById,
                cacheChats = chatRepo::cacheChats,
                fetchChatById = { token, id ->
                    ChatNetworkRepository().chats(token).getOrNull()
                        ?.find { it.id == id }
                        ?.toDomainChat()
                },
                getRecentMessages = messageRepo::getRecentMessages,
                getOlderMessages = messageRepo::getOlderMessages,
                getLatestIncomingMessage = messageRepo::getLatestIncomingMessage,
                chatUnreadCount = ChatDetailDataAccess::chatUnreadCount,
                groupLifecycleService = groupLifecycleService,
                planChatLoad = ChatDetailLoadCoordinator::planChatLoad,
                planLoadFailure = ChatDetailLoadCoordinator::planLoadFailure,
                presentMembers = groupSecurityStateController::presentMembers,
                initialHistoryLoaded = timelineStateController::initialHistoryLoaded,
                refreshPinnedMessages = pinStarController::refreshPinnedMessages,
                cipherController = sessionCipherController,
                loadGroupCandidates = botGroupActionController::loadGroupCandidates,
                refreshBotCommands = botGroupActionController::refreshBotCommands,
                refreshBlockState = moderationController::refreshBlockState,
                scheduledMessageController = scheduledMessageController,
                refreshIdentitySafetyState = identityVerificationController::refreshIdentitySafetyState,
                groupMessagingCoordinator = groupMessagingCoordinator,
                prefetchRecentGroupCounts = readReceiptCoordinator::prefetchRecentGroupCounts,
                text = { message, args -> host.text(chatMessageLoadingTextResId(message), *args) },
                quantityText = { message, quantity, args ->
                    host.quantityText(chatMessageLoadingTextResId(message), quantity, *args)
                },
                withLocalNickname = host::withLocalNickname,
                requestMediaAttachment = host::requestMediaAttachment,
                maybeGenerateUnreadSummary = host::maybeGenerateUnreadSummary,
                armSecretDisappearing = host::armSecretDisappearing,
                showNewDeviceHistoryBanner = host::maybeShowNewDeviceHistoryBanner,
                isLocalUriReadable = { uri -> MediaCache.isReadableLocalUri(application, uri) },
                enqueueReadReceipt = enqueueReadReceipt,
                emitChatRead = ChatDetailAccess::emitChatRead,
                currentToken = { CurrentSession.snapshot().token.orEmpty() },
                sessionMayContinue = { userId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = userId)
                },
            )
        }
    }

    val outgoingHydrationController: ChatOutgoingHydrationController by lazy {
        with(deps) {
            ChatOutgoingHydrationController(
                uiState = host._uiState,
                cipherController = sessionCipherController,
                setActiveChatId = { host.activeChatId = it },
                currentUserId = { host.currentUserId },
                getUserById = userRepo::getUserById,
                session = { CurrentSession.snapshot() },
                sessionGeneration = ChatDetailAccess::currentSessionGeneration,
                purgeInProgress = SecureSessionManager::isPurgeInProgress,
                text = { message, args -> host.text(chatOutgoingHydrationTextResId(message), *args) },
                quantityText = { message, quantity, args ->
                    host.quantityText(chatOutgoingHydrationTextResId(message), quantity, *args)
                },
            )
        }
    }

    val sessionTeardownController: ChatSessionTeardownController by lazy {
        with(deps) {
            ChatSessionTeardownController(
                uiState = host._uiState,
                scope = ChatDetailAccess.applicationScope,
                draftsFeatureEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CHAT_DRAFTS) },
                cancelRecording = { voiceRecorder.cancelRecording() },
                stopVoicePlayback = { com.maodouchat.util.VoicePlayer.stop() },
                clearRealtime = realtimeController::clear,
                cipherController = sessionCipherController,
                getActiveChatId = { host.activeChatId },
                stopLiveLocationSharing = host::stopLiveLocationSharing,
                stopRecordingMeter = host::stopRecordingMeter,
                cancelAiAutoRetryJobs = {
                    aiBookkeeping.aiAutoRetryJobs.values.forEach { it.cancel() }
                    aiBookkeeping.aiAutoRetryJobs.clear()
                    aiBookkeeping.aiAutoRetryAt.clear()
                },
                cancelDraftSaveJob = {
                    draftBookkeeping.draftSaveJob?.cancel()
                    draftBookkeeping.draftSaveJob = null
                },
                clearReadSeen = { readReceiptBookkeeping.readSeenMessages.clearAll() },
                takePendingReadWatermark = {
                    readReceiptBookkeeping.pendingReadWatermarkMessageId.also {
                        readReceiptBookkeeping.pendingReadWatermarkMessageId = null
                    }
                },
                cancelMarkReadJob = {
                    readReceiptBookkeeping.markReadJob?.cancel()
                    readReceiptBookkeeping.markReadJob = null
                },
                persistDraft = { ownerUserId, chatId, text ->
                    if (text.isBlank()) {
                        chatDraftDao.delete(ownerUserId, chatId)
                    } else {
                        chatDraftDao.upsert(
                            ChatDraftEntity(
                                ownerUserId = ownerUserId,
                                chatId = chatId,
                                text = text,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                },
                ownerUserId = { CurrentSession.ownerUserId() },
                sessionMayContinue = { userId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = userId)
                },
                sessionToken = { CurrentSession.snapshot().token },
                sessionUserId = { CurrentSession.snapshot().userId },
                enqueueReadReceipt = enqueueReadReceipt,
                clearPendingReadReceipt = { owner, chatId, watermark ->
                    ChatDetailDataAccess.pendingReadReceiptStore().clear(owner, chatId, watermark)
                },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }
}

internal val ChatDetailDeps.identityVerificationController: IdentityVerificationController
    get() = session.identityVerificationController

internal val ChatDetailDeps.sessionCipherController: ChatSessionCipherController
    get() = session.sessionCipherController

internal val ChatDetailDeps.messageLoadingController: ChatMessageLoadingController
    get() = session.messageLoadingController

internal val ChatDetailDeps.outgoingHydrationController: ChatOutgoingHydrationController
    get() = session.outgoingHydrationController

internal val ChatDetailDeps.sessionTeardownController: ChatSessionTeardownController
    get() = session.sessionTeardownController
