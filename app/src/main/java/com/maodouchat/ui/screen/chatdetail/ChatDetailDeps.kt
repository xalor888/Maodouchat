package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.domain.messaging.AiConversationProfileSource
import com.maodouchat.attachment.AttachmentDownloadCoordinator
import com.maodouchat.attachment.AttachmentTransferSummaryRepository
import com.maodouchat.attachment.DefaultAttachmentIntentController
import com.maodouchat.attachment.DefaultAttachmentPreparationService
import com.maodouchat.domain.messaging.AiOperationRecord
import com.maodouchat.domain.messaging.ChatAiOperationsController
import com.maodouchat.domain.messaging.ChatNudgeSender
import com.maodouchat.domain.messaging.ChatOutgoingFacade
import com.maodouchat.domain.messaging.ChatRetrySender
import com.maodouchat.domain.messaging.OutgoingConversationErrors
import com.maodouchat.domain.messaging.OutgoingConversationRequest
import com.maodouchat.domain.messaging.ScheduledMessageController
import com.maodouchat.domain.messaging.ChatOutgoingHydrationController
import com.maodouchat.domain.messaging.ChatSessionCipherController
import com.maodouchat.domain.messaging.ChatVoicePlaybackReporter
import com.maodouchat.domain.messaging.ChatComposerSendController
import com.maodouchat.domain.messaging.ChatInlineSendController
import com.maodouchat.domain.messaging.ChatGroupRevisionHandler
import com.maodouchat.domain.messaging.ChatMessageLoadingController
import com.maodouchat.domain.messaging.ChatMessageMutationController
import com.maodouchat.domain.messaging.ChatMessagePreviewController
import com.maodouchat.domain.messaging.ChatMessageStatusObservationController
import com.maodouchat.domain.messaging.IdentityVerificationController
import com.maodouchat.domain.messaging.ChatSessionTeardownController
import com.maodouchat.domain.messaging.ChatExportController
import com.maodouchat.domain.messaging.ChatFileTransferController
import com.maodouchat.domain.messaging.ChatRealtimeController
import com.maodouchat.domain.messaging.ChatRealtimeText
import com.maodouchat.domain.messaging.UserPresenceSnapshot
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.entity.ChatDraftEntity
import com.maodouchat.data.repository.ChatNetworkRepository
import com.maodouchat.data.repository.UserNetworkRepository
import com.maodouchat.domain.messaging.AttachmentIntentController
import com.maodouchat.domain.messaging.DefaultConversationForwardCoordinator
import com.maodouchat.domain.conversation.ChatAttachmentObservationController
import com.maodouchat.domain.conversation.ChatCaptureAlertController
import com.maodouchat.domain.conversation.ChatContactCardController
import com.maodouchat.domain.conversation.ChatGroupCallController
import com.maodouchat.domain.conversation.ChatDetailLoadCoordinator
import com.maodouchat.domain.conversation.ChatGroupSecurityStateController
import com.maodouchat.domain.conversation.ChatJumpController
import com.maodouchat.core.model.ChatMediaStateController
import com.maodouchat.domain.conversation.ChatMessageObservationController
import com.maodouchat.domain.conversation.ChatModerationController
import com.maodouchat.domain.conversation.ChatPinStarController
import com.maodouchat.domain.conversation.ChatReadReceiptCoordinator
import com.maodouchat.domain.conversation.ChatReminderController
import com.maodouchat.domain.conversation.ChatSearchSelectionStateController
import com.maodouchat.domain.conversation.ChatSettingToggleController
import com.maodouchat.domain.conversation.ChatTimelineStateController
import com.maodouchat.domain.groups.ChatBotGroupActionController
import com.maodouchat.domain.groups.GroupLifecycleCoordinator
import com.maodouchat.core.model.GroupLifecycleService
import com.maodouchat.group.createAndroidGroupLifecycleService
import com.maodouchat.core.model.ConversationMessageMutationCoordinator
import com.maodouchat.domain.messaging.ConversationReactionCoordinator
import com.maodouchat.core.model.MessagingV2EventOutbox
import com.maodouchat.core.model.MessagingV2MutationFacade
import com.maodouchat.notification.MessageNotificationService
import com.maodouchat.scheduling.AndroidConversationScheduleBackend
import com.maodouchat.core.model.ChatScheduleController
import com.maodouchat.core.model.ConversationScheduleCoordinator
import com.maodouchat.util.ChatExport
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.util.VoiceRecorder
import com.maodouchat.domain.messaging.AiChatClassificationSource
import com.maodouchat.domain.messaging.AiEmotionReplySource
import com.maodouchat.domain.messaging.AiWeeklyReportSource
import com.maodouchat.domain.messaging.ChatDetailAiBookkeeping
import com.maodouchat.domain.messaging.ChatDetailDraftBookkeeping
import com.maodouchat.domain.messaging.ChatDetailLiveLocationBookkeeping
import com.maodouchat.domain.messaging.ChatDetailReadReceiptBookkeeping
import com.maodouchat.core.crypto.ChatDetailDecryptStatus
import com.maodouchat.core.model.DecryptTexts
import com.maodouchat.domain.messaging.MessageTerminalStore
import com.maodouchat.domain.messaging.ReactionMutationPolicy
import com.maodouchat.domain.messaging.VoiceRecordingWaveform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import com.maodouchat.domain.groups.toDomainChat
// 构造顺序有语义：后面的协调器引用前面构造出来的仓库。
internal class ChatDetailDeps(
    internal val application: Application,
    internal val host: ChatDetailViewModel,
) {
    internal val runtime: ChatDetailDepsRuntime by lazy { ChatDetailDepsRuntime(this) }
    internal val transfer: ChatDetailDepsTransfer by lazy { ChatDetailDepsTransfer(this) }
    internal val messaging: ChatDetailDepsMessaging by lazy { ChatDetailDepsMessaging(this) }
    internal val session: ChatDetailDepsSession by lazy { ChatDetailDepsSession(this) }

    internal val aiConversationProfileSource: AiConversationProfileSource = com.maodouchat.chatdetail.ChatDetailDataAccess.aiConversationProfileSource(application)
    internal val aiChatClassificationSource: AiChatClassificationSource = com.maodouchat.chatdetail.ChatDetailDataAccess.aiChatClassificationSource(application)
    internal val aiEmotionReplySource: AiEmotionReplySource = com.maodouchat.chatdetail.ChatDetailDataAccess.aiEmotionReplySource(application)
    internal val aiWeeklyReportSource: AiWeeklyReportSource = com.maodouchat.chatdetail.ChatDetailDataAccess.aiWeeklyReportSource(application)
    internal val messageRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.messageRepo()
    internal val attachmentDownloadCoordinator = AttachmentDownloadCoordinator(
        context = application,
        messageStore = messageRepo,
        isSecretChat = { message -> host._uiState.value.isSecretChat == true || com.maodouchat.security.SecretChatCapabilities.forChat(message.chatId).isSecretChat },
        onProgress = host::updateFileTransferProgress,
        onMessageUpdated = { updated -> host._uiState.update { state -> state.copy(messages = state.messages.map { current -> if (current.id == updated.id) updated else current }) } },
    )
    internal val messagePreviewController = ChatMessagePreviewController(
        chatProvider = { host._uiState.value.chat }, contactProvider = { host._uiState.value.contact },
        currentUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        textProvider = { kind, args -> host.text(chatMessagePreviewTextResId(kind), *args) },
        emitListPreview = { chatId, preview, typeName, playSendSound -> com.maodouchat.chatdetail.ChatDetailAccess.emitMessageSent(chatId, preview, typeName, playSendSound = playSendSound) },
        allowsSearchIndex = { chatId -> com.maodouchat.domain.messaging.ConversationPrivacyPolicy.allows(com.maodouchat.security.SecretChatCapabilities.forChat(chatId), com.maodouchat.domain.messaging.PrivacyAction.SEARCH) },
        indexMessage = { message -> com.maodouchat.chatdetail.ChatDetailDataAccess.messageSearchRepository().indexMessage(message) },
        logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
    )
    internal val messageGateway by lazy { com.maodouchat.chatdetail.ChatDetailDataAccess.messageGateway(messageStore = messageRepo, outbox = com.maodouchat.chatdetail.ChatDetailAccess.messagingOutbox, indexMessage = messagePreviewController::indexSearchableMessage) }
    // App 作用域单例：主聊天、Agent、快捷回复共用同一持久化幂等台账。
    // 幂等键由 Room 持久化，跨进程与每次访问不再归零。
    internal val commandFacade
        get() = com.maodouchat.chatdetail.ChatDetailAccess.conversationCommandFacade()
    internal val attachmentIntentController: AttachmentIntentController by lazy {
        DefaultAttachmentIntentController(context = application, transferRepository = com.maodouchat.chatdetail.ChatDetailDataAccess.attachmentTransferRepository(application), preparationService = DefaultAttachmentPreparationService(application), messageStore = messageRepo,
            commandFacade = commandFacade, ownerUserId = { host.currentUserId }, onProgress = { id, completed, total -> host.updateFileTransferProgress(id, completed, total, 0f, 0.35f) })
    }
    internal val chatLockRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.chatLockRepo()
    internal val secretTtlRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.secretTtlRepo()
    internal val messageTerminalStore = MessageTerminalStore(
        deleteCachedMedia = { messageId -> MediaCache.deleteCachedMediaForMessage(application, messageId) }, deleteSearchDocument = com.maodouchat.chatdetail.ChatDetailDataAccess.messageSearchDao()::deleteDocument, deleteLocalMessage = messageRepo::deleteMessage, upsertLocalMessage = { message -> messageRepo.applyRevokedMessage(message) }
    )
    internal val messagingMutationFacade = MessagingV2MutationFacade(
        eventOutbox = MessagingV2EventOutbox { conversationId, event, groupRevision -> com.maodouchat.chatdetail.ChatDetailAccess.messagingOutbox.enqueueEvent(conversationId, event, groupRevision) },
        persistDeleted = messageTerminalStore::persistDeleted,
        persistRevoked = messageTerminalStore::persistRevoked,
        persistEdited = messageRepo::applyEditedMessage,
        persistReaction = { original, reactions, actorUserId, reactionEmoji ->
            val reactedAt = reactions.lastOrNull { it.userId == actorUserId }?.reactedAt ?: System.currentTimeMillis()
            messageRepo.mutateMessageReactions(original.id) { existing -> ReactionMutationPolicy.apply(existing = existing, actorUserId = actorUserId, emoji = reactionEmoji, reactedAt = reactedAt) }
        },
        indexMessage = messagePreviewController::indexSearchableMessage,
        cleanupAttachment = host::cleanupAttachmentForMessage,
        refreshConversationPreview = com.maodouchat.chatdetail.ChatDetailAccess::emitChatListPreviewRefresh,
        isOwnerSessionCurrent = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        cleanupTerminalNotification = { message -> if (com.maodouchat.notification.NotificationCenterAccess.repository.removeMessageReferences(message.id)) { com.maodouchat.notification.MessageNotificationService.cancelMessage(application, message.chatId) } },
    )
    internal val conversationMessageMutationCoordinator = ConversationMessageMutationCoordinator(messagingMutationFacade)
    internal val conversationReactionCoordinator = ConversationReactionCoordinator(messagingMutationFacade)
    internal val aiSummaryRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.aiSummaryRepo()
    internal val aiTaskRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.aiTaskRepo()
    internal val aiOperationRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.aiOperationRepo()
    internal val userRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.userRepo()
    internal val chatRepo = com.maodouchat.chatdetail.ChatDetailDataAccess.chatRepo()
    internal val chatDraftDao = com.maodouchat.chatdetail.ChatDetailDataAccess.chatDraftDao()
    internal val outgoingFacade by lazy {
        ChatOutgoingFacade(
            getCachedConversation = chatRepo::getChatById,
            fetchConversations = { liveToken -> ChatNetworkRepository().chats(liveToken).getOrThrow().map { it.toDomainChat() } },
            createDirectConversation = { liveToken, recipientId, secret -> ChatNetworkRepository().createChat(liveToken, listOf(recipientId), isGroup = false, groupName = null, chatType = if (secret) com.maodouchat.domain.conversation.SecretChatPolicy.CHAT_TYPE else null).getOrThrow().toDomainChat() },
            cacheConversation = { chatRepo.cacheChats(listOf(it)) },
            ensureLocalCryptoReady = signalProtocol::ensureLocalCryptoReady,
            isBotUserId = com.maodouchat.core.model.BotCommandPolicy::isBotUserId,
            isOwnerSessionCurrent = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
            errors = OutgoingConversationErrors(
                notLoggedIn = { host.text(R.string.chat_not_logged_in) }, recipientNotReady = { host.text(R.string.chat_recipient_not_ready) }, cannotSendToSelf = { host.text(R.string.chat_cannot_send_self) },
            ),
            currentRequest = {
                val state = host._uiState.value
                OutgoingConversationRequest(
                    ownerUserId = host.currentUserId,
                    authToken = host.token,
                    activeConversationId = host.activeChatId,
                    constructorConversationId = host.chatId,
                    paintedConversation = state.chat,
                    activeContactId = state.contact.id,
                    createSecretConversation = state.chat?.isSecret == true || state.isSecretChat == true,
                )
            },
            hydrateConversation = host::hydrateOutgoingChat,
            stageDurableMessage = { message, groupRevision, body, type -> messageGateway.stageAndEnqueue(message, groupRevision, body, type) },
            retryDurableMessage = { message, groupRevision, body, type -> messageGateway.retry(message, groupRevision, body, type) },
            persistFailedMessage = messageRepo::insertMessage, onConvergenceWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            currentOwnerUserId = { host.currentUserId },
            currentAuthToken = { host.token },
            findCachedDirectConversation = chatRepo::findCachedDirectChat,
            createOfflineDirectConversation = chatRepo::createOfflineDirectChat,
            commandFacade = commandFacade,
        )
    }
    internal val conversationScheduleCoordinator = ConversationScheduleCoordinator(
        ownerUserId = { com.maodouchat.session.CurrentSession.ownerUserId() },
        backend = AndroidConversationScheduleBackend(application),
    )
    internal val chatScheduleController = ChatScheduleController(
        coordinator = conversationScheduleCoordinator,
        scheduledMessagesEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.SCHEDULED_MESSAGES) },
    )
    internal val conversationLocalStateCoordinator = com.maodouchat.chatdetail.ChatDetailAccess.conversationLocalStateCoordinator(
        scheduleCoordinator = conversationScheduleCoordinator,
    )
    internal val voiceRecorder = VoiceRecorder(application)
    internal val recordingWaveformBuffer = VoiceRecordingWaveform()
    internal var recordingMeterJob: Job? = null
    internal val signalProtocol: SignalProtocol = com.maodouchat.crypto.SignalProtocolAccess.protocol
    internal val groupMessagingCoordinator = com.maodouchat.group.GroupDetailAccess.groupMessagingCoordinator(application)
    internal val groupLifecycleCoordinator = GroupLifecycleCoordinator(
        ownerUserId = { com.maodouchat.session.CurrentSession.ownerUserId() },
        token = { com.maodouchat.session.CurrentSession.snapshot().token.orEmpty() },
        sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        fetchChat = { liveToken, targetChatId -> ChatNetworkRepository().chats(liveToken).map { chats -> chats.firstOrNull { it.id == targetChatId } } },
        invalidateEpoch = groupMessagingCoordinator::invalidateSenderKey,
    )
    internal val groupLifecycleService: GroupLifecycleService by lazy {
        createAndroidGroupLifecycleService(
            coordinator = groupLifecycleCoordinator,
            membershipStore = com.maodouchat.group.GroupDetailAccess.groupMembershipStore,
        )
    }
    internal val conversationForwardCoordinator by lazy {
        DefaultConversationForwardCoordinator(
            ownerUserId = { com.maodouchat.session.CurrentSession.ownerUserId() },
            token = { com.maodouchat.session.CurrentSession.snapshot().token.orEmpty() },
            sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
            fetchTargets = { _ ->
                val cached = chatRepo.getAllChats().first()
                Result.success(cached)
            },
            resolveTargets = { _, targets -> targets.mapNotNull { chatRepo.getChatById(it.id) ?: it } },
            stageMessage = { message, groupRevision ->
                messageGateway.stageAndEnqueue(message, groupRevision, message.content, message.type)
            },
            commandFacade = commandFacade,
            attachmentIntentController = attachmentIntentController,
            getMessageById = { id -> messageRepo.getMessageById(id) },
            getChatById = { id -> chatRepo.getChatById(id) },
            isChatLocked = { id -> !com.maodouchat.security.ChatLockSession.isUnlocked(id) && (chatLockRepo.get(id) != null) },
            onDurableMessage = { message ->
                if (message.chatId == host.activeChatId) {
                    host._uiState.update { state ->
                        state.copy(messages = mergeMessageVersions(state.messages, listOf(message)))
                    }
                }
            },
            onMessageSent = { targetChatId, preview, type -> com.maodouchat.chatdetail.ChatDetailAccess.emitMessageSent(targetChatId, preview, type.name) },
            preview = { type, content -> host.forwardPreview(type, content) },
        )
    }
    internal val aiMessageResultStore = com.maodouchat.chatdetail.ChatDetailDataAccess.aiMessageResultStore()
    internal val readReceiptBookkeeping = ChatDetailReadReceiptBookkeeping()
    internal val aiBookkeeping = ChatDetailAiBookkeeping()
    internal val liveLocationBookkeeping = ChatDetailLiveLocationBookkeeping()
    internal val draftBookkeeping = ChatDetailDraftBookkeeping()
    internal val attachmentPreparationJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    internal val inlineSendCompletions = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    internal val timelineStateController = ChatTimelineStateController(::mergeMessageVersions)
    internal val searchSelectionStateController = ChatSearchSelectionStateController()
    internal val groupSecurityStateController = ChatGroupSecurityStateController()
    internal val mediaStateController = ChatMediaStateController()
    internal val readReceiptCoordinator = ChatReadReceiptCoordinator(
        scope = host.viewModelScope,
        dao = com.maodouchat.chatdetail.ChatDetailDataAccess.readReceiptSource(),
        currentUserId = { host.currentUserId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        receiptsEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.READ_RECEIPTS) },
        errorMessage = { error -> userFacingErrorCopy(error, host.text(R.string.chat_read_details_failed)) },
    )
    internal val pinStarController = ChatPinStarController(
        messagePinEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.MESSAGE_PIN) },
        messageStarringEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.MESSAGE_STARRING) },
        secretStarBlockEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.SECRET_STAR_BLOCK) },
        pinStarGateway = PinStarNetworkGateway(),
        scope = host.viewModelScope,
        chatId = { host.chatId },
        ownerUserId = { host.currentUserId },
        token = { host.token },
        sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        persistMessage = messageRepo::insertMessage,
        text = { message, args -> host.text(pinStarMessageResId(message), *args) },
    )
    internal val nudgeSender = ChatNudgeSender(
        scope = host.viewModelScope,
        nudgeEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.NUDGE) },
        activeChatId = { host.activeChatId }, chatId = { host.chatId },
        ownerUserId = { host.currentUserId },
        token = { host.token },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        mergeMessages = ::mergeMessageVersions,
        emitListPreviewForDecrypted = messagePreviewController::emitListPreviewForDecrypted,
        outgoingFacade = outgoingFacade,
        text = { message, args -> host.text(chatSenderMessageResId(message), *args) },
        sendFailureText = { kind -> host.text(sendFailureMessageResId(kind)) },
    )
    internal val retrySender = ChatRetrySender(
        scope = host.viewModelScope, ownerUserId = { host.currentUserId },
        token = { host.token },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        outgoingFacade = outgoingFacade,
        persistMessage = messageRepo::insertMessage,
        sendAttachmentRetry = { uriString, type, messageId, message -> host.sendEncryptedAttachment(uriString.toUri(), type, messageId, message) },
        text = { message, args -> host.text(chatSenderMessageResId(message), *args) },
        logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
    )
    internal val attachmentSender = ChatAttachmentSender(
        scope = host.viewModelScope,
        activeChatId = { host.activeChatId },
        ownerUserId = { host.currentUserId },
        token = { host.token },
        mediaUploadEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.MEDIA_UPLOAD) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        mergeMessages = ::mergeMessageVersions,
        attachmentIntentController = attachmentIntentController,
        getMessageById = messageRepo::getMessageById,
        persistMessage = messageRepo::insertMessage,
        resumeFileTransfer = host::resumeFileTransfer,
        preparationJobs = attachmentPreparationJobs,
        currentSessionUserId = { com.maodouchat.session.CurrentSession.snapshot().userId.orEmpty() },
        attachmentErrorText = host::attachmentErrorText,
        text = { id, args -> host.text(id, *args) },
    )
    internal val moderationController = ChatModerationController(
        moderationGateway = ChatModerationNetworkGateway(),
        moderationEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.BLOCK_REPORT) },
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message, args -> host.text(chatModerationMessageResId(message), *args) },
    )
    internal val botGroupActionController = ChatBotGroupActionController(
        scope = host.viewModelScope,
        groupLifecycleCoordinator = groupLifecycleCoordinator,
        botGroupActionGateway = BotGroupActionNetworkGateway(),
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        sessionActive = { ownerUserId -> com.maodouchat.security.BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message, args -> host.text(botGroupActionMessageResId(message), *args) },
        quantityText = { message, quantity, args -> host.quantityText(botGroupActionMessageResId(message), quantity, *args) },
        logWarning = { android.util.Log.w("ChatDetail", it) },
    )
    internal val enqueueReadReceipt: suspend (String, String, Long?) -> Unit = { conversationId, throughMessageId, groupRevision ->
        com.maodouchat.chatdetail.ChatDetailAccess.messagingOutbox.enqueueReadReceipt(conversationId, throughMessageId, groupRevision)
    }
    internal var lastCapturePeerNotifyAt = 0L
    internal val recipientId: String get() = host._uiState.value.contact.id
}
