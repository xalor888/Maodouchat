package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.crypto.ChatDetailDecryptStatus
import com.maodouchat.core.model.BotCommandPolicy
import com.maodouchat.core.model.ConversationMessageMutationCoordinator
import com.maodouchat.core.model.DecryptTexts
import com.maodouchat.core.model.MessagingV2EventOutbox
import com.maodouchat.core.model.MessagingV2MutationFacade
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.data.repository.ChatNetworkRepository
import com.maodouchat.domain.conversation.SecretChatPolicy
import com.maodouchat.domain.groups.toDomainChat
import com.maodouchat.domain.messaging.ChatComposerSendController
import com.maodouchat.domain.messaging.ChatInlineSendController
import com.maodouchat.domain.messaging.ChatMessageMutationController
import com.maodouchat.domain.messaging.ChatMessagePreviewController
import com.maodouchat.domain.messaging.ChatNudgeSender
import com.maodouchat.domain.messaging.ChatOutgoingFacade
import com.maodouchat.domain.messaging.ChatRetrySender
import com.maodouchat.domain.messaging.ConversationPrivacyPolicy
import com.maodouchat.domain.messaging.ConversationReactionCoordinator
import com.maodouchat.domain.messaging.DefaultConversationForwardCoordinator
import com.maodouchat.domain.messaging.OutgoingConversationErrors
import com.maodouchat.domain.messaging.OutgoingConversationRequest
import com.maodouchat.domain.messaging.PrivacyAction
import com.maodouchat.domain.messaging.ReactionMutationPolicy
import com.maodouchat.notification.MessageNotificationService
import com.maodouchat.notification.NotificationCenterAccess
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.ChatLockSession
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

internal class ChatDetailMessagingDeps(
    private val application: Application,
    private val host: ChatDetailViewModel,
    private val core: ChatDetailCoreDeps,
    private val attachment: ChatDetailAttachmentDeps,
    private val groupSecurity: ChatDetailGroupSecurityDeps,
) {
    internal val messagePreviewController = ChatMessagePreviewController(
        chatProvider = { host._uiState.value.chat },
        contactProvider = { host._uiState.value.contact },
        currentUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        textProvider = { kind, args -> host.text(chatMessagePreviewTextResId(kind), *args) },
        emitListPreview = { chatId, preview, typeName, playSendSound ->
            ChatDetailAccess.emitMessageSent(chatId, preview, typeName, playSendSound = playSendSound)
        },
        allowsSearchIndex = { chatId ->
            ConversationPrivacyPolicy.allows(SecretChatCapabilities.forChat(chatId), PrivacyAction.SEARCH)
        },
        indexMessage = { message -> ChatDetailDataAccess.messageSearchRepository().indexMessage(message) },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val messageGateway by lazy {
        ChatDetailDataAccess.messageGateway(
            messageStore = core.messageRepo,
            outbox = ChatDetailAccess.messagingOutbox,
            indexMessage = messagePreviewController::indexSearchableMessage,
        )
    }

    internal val messagingMutationFacade = MessagingV2MutationFacade(
        eventOutbox = MessagingV2EventOutbox { conversationId, event, groupRevision ->
            ChatDetailAccess.messagingOutbox.enqueueEvent(conversationId, event, groupRevision)
        },
        persistDeleted = core.messageTerminalStore::persistDeleted,
        persistRevoked = core.messageTerminalStore::persistRevoked,
        persistEdited = core.messageRepo::applyEditedMessage,
        persistReaction = { original, reactions, actorUserId, reactionEmoji ->
            val reactedAt = reactions.lastOrNull { it.userId == actorUserId }?.reactedAt ?: System.currentTimeMillis()
            core.messageRepo.mutateMessageReactions(original.id) { existing ->
                ReactionMutationPolicy.apply(
                    existing = existing,
                    actorUserId = actorUserId,
                    emoji = reactionEmoji,
                    reactedAt = reactedAt,
                )
            }
        },
        indexMessage = messagePreviewController::indexSearchableMessage,
        cleanupAttachment = host::cleanupAttachmentForMessage,
        refreshConversationPreview = ChatDetailAccess::emitChatListPreviewRefresh,
        isOwnerSessionCurrent = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        cleanupTerminalNotification = { message ->
            if (NotificationCenterAccess.repository.removeMessageReferences(message.id)) {
                MessageNotificationService.cancelMessage(application, message.chatId)
            }
        },
    )

    internal val conversationMessageMutationCoordinator = ConversationMessageMutationCoordinator(messagingMutationFacade)
    internal val conversationReactionCoordinator = ConversationReactionCoordinator(messagingMutationFacade)

    internal val outgoingFacade by lazy {
        ChatOutgoingFacade(
            getCachedConversation = core.chatRepo::getChatById,
            fetchConversations = { liveToken -> ChatNetworkRepository().chats(liveToken).getOrThrow().map { it.toDomainChat() } },
            createDirectConversation = { liveToken, recipientId, secret ->
                ChatNetworkRepository().createChat(
                    liveToken,
                    listOf(recipientId),
                    isGroup = false,
                    groupName = null,
                    chatType = if (secret) SecretChatPolicy.CHAT_TYPE else null,
                ).getOrThrow().toDomainChat()
            },
            cacheConversation = { core.chatRepo.cacheChats(listOf(it)) },
            ensureLocalCryptoReady = core.signalProtocol::ensureLocalCryptoReady,
            isBotUserId = BotCommandPolicy::isBotUserId,
            isOwnerSessionCurrent = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
            errors = OutgoingConversationErrors(
                notLoggedIn = { host.text(R.string.chat_not_logged_in) },
                recipientNotReady = { host.text(R.string.chat_recipient_not_ready) },
                cannotSendToSelf = { host.text(R.string.chat_cannot_send_self) },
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
            stageDurableMessage = { message, groupRevision, body, type ->
                messageGateway.stageAndEnqueue(message, groupRevision, body, type)
            },
            retryDurableMessage = { message, groupRevision, body, type ->
                messageGateway.retry(message, groupRevision, body, type)
            },
            persistFailedMessage = core.messageRepo::insertMessage,
            onConvergenceWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
            currentOwnerUserId = { host.currentUserId },
            currentAuthToken = { host.token },
            findCachedDirectConversation = core.chatRepo::findCachedDirectChat,
            createOfflineDirectConversation = core.chatRepo::createOfflineDirectChat,
            commandFacade = core.commandFacade,
        )
    }

    internal val conversationForwardCoordinator by lazy {
        DefaultConversationForwardCoordinator(
            ownerUserId = { CurrentSession.ownerUserId() },
            token = { CurrentSession.snapshot().token.orEmpty() },
            sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
            fetchTargets = { _ ->
                val cached = core.chatRepo.getAllChats().first()
                Result.success(cached)
            },
            resolveTargets = { _, targets -> targets.mapNotNull { core.chatRepo.getChatById(it.id) ?: it } },
            stageMessage = { message, groupRevision ->
                messageGateway.stageAndEnqueue(message, groupRevision, message.content, message.type)
            },
            commandFacade = core.commandFacade,
            attachmentIntentController = attachment.attachmentIntentController,
            getMessageById = { id -> core.messageRepo.getMessageById(id) },
            getChatById = { id -> core.chatRepo.getChatById(id) },
            isChatLocked = { id -> !ChatLockSession.isUnlocked(id) && (core.chatLockRepo.get(id) != null) },
            onDurableMessage = { message ->
                if (message.chatId == host.activeChatId) {
                    host._uiState.update { state ->
                        state.copy(messages = mergeMessageVersions(state.messages, listOf(message)))
                    }
                }
            },
            onMessageSent = { targetChatId, preview, type -> ChatDetailAccess.emitMessageSent(targetChatId, preview, type.name) },
            preview = { type, content -> host.forwardPreview(type, content) },
        )
    }

    internal val nudgeSender = ChatNudgeSender(
        scope = host.viewModelScope,
        nudgeEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.NUDGE) },
        activeChatId = { host.activeChatId },
        chatId = { host.chatId },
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
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        outgoingFacade = outgoingFacade,
        persistMessage = core.messageRepo::insertMessage,
        sendAttachmentRetry = { uriString, type, messageId, message ->
            host.sendEncryptedAttachment(uriString.toUri(), type, messageId, message)
        },
        text = { message, args -> host.text(chatSenderMessageResId(message), *args) },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val messageMutationController = ChatMessageMutationController(
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        text = { message -> host.text(chatMessageMutationTextResId(message)) },
        currentGroupRevision = host::currentGroupRevision,
        composeContentWithMeta = host::composeContentWithMeta,
        requireReactions = host::requireReactions,
        projectMessageMutation = host::projectMessageMutation,
        mutationCoordinator = conversationMessageMutationCoordinator,
        reactionCoordinator = conversationReactionCoordinator,
        messageRevokeEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MESSAGE_REVOKE) },
        messageEditEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MESSAGE_EDIT) },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val composerSendController = ChatComposerSendController(
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        chatId = { host.chatId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        textProvider = host::text,
        requireSilentSend = { host.requireSilentSend() },
        composeContentWithMeta = host::composeContentWithMeta,
        mergeMessages = ::mergeMessageVersions,
        clearDraft = { host.clearDraft() },
        maybeForwardBotInbox = groupSecurity.botGroupActionController::maybeForwardBotInbox,
        outgoingFacade = outgoingFacade,
        mentionsEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MENTIONS) },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
        sendInFlightRes = R.string.chat_send_in_flight,
        sendEmptyRes = R.string.chat_send_empty,
        sessionExpiredRes = R.string.error_session_expired,
        blockedUserStatusRes = R.string.chat_blocked_user_status,
        mentionEveryoneRestrictedRes = R.string.chat_mention_everyone_restricted,
        sendFailureText = { kind -> host.text(sendFailureMessageResId(kind)) },
    )

    internal val inlineSendController = ChatInlineSendController(
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        token = { host.token },
        activeChatId = { host.activeChatId },
        updateState = { transform -> host._uiState.update(transform) },
        textProvider = host::text,
        mergeMessages = ::mergeMessageVersions,
        completions = core.inlineSendCompletions,
        outgoingFacade = outgoingFacade,
        onMessageSent = { chatId, preview, typeName -> ChatDetailAccess.emitMessageSent(chatId, preview, typeName) },
        sessionExpiredRes = R.string.error_session_expired,
        sendFailureText = { kind -> host.text(sendFailureMessageResId(kind)) },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
    )

    internal val decryptStatus by lazy {
        ChatDetailDecryptStatus(
            gate = core.signalProtocol,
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
