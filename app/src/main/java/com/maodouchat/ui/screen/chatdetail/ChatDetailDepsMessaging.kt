package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.attachment.AttachmentTransferScheduler
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.domain.conversation.ChatAttachmentObservationController
import com.maodouchat.domain.conversation.ChatContactCardController
import com.maodouchat.domain.conversation.ChatReminderController
import com.maodouchat.domain.messaging.AiOperationRecord
import com.maodouchat.domain.messaging.ChatAiOperationsController
import com.maodouchat.domain.messaging.ChatComposerSendController
import com.maodouchat.domain.messaging.ChatGroupRevisionHandler
import com.maodouchat.domain.messaging.ChatInlineSendController
import com.maodouchat.domain.messaging.ChatMessageMutationController
import com.maodouchat.domain.messaging.ScheduledMessageController
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class ChatDetailDepsMessaging(
    private val deps: ChatDetailDeps,
) {
    val messageMutationController: ChatMessageMutationController by lazy {
        with(deps) {
            ChatMessageMutationController(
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
                messageRevokeEnabled = {
                    RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MESSAGE_REVOKE)
                },
                messageEditEnabled = {
                    RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MESSAGE_EDIT)
                },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }

    val composerSendController: ChatComposerSendController by lazy {
        with(deps) {
            ChatComposerSendController(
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
                maybeForwardBotInbox = botGroupActionController::maybeForwardBotInbox,
                outgoingFacade = outgoingFacade,
                mentionsEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.MENTIONS) },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
                sendInFlightRes = R.string.chat_send_in_flight,
                sendEmptyRes = R.string.chat_send_empty,
                sessionExpiredRes = R.string.error_session_expired,
                blockedUserStatusRes = R.string.chat_blocked_user_status,
                mentionEveryoneRestrictedRes = R.string.chat_mention_everyone_restricted,
                sendFailureText = { kind -> host.text(sendFailureMessageResId(kind)) },
            )
        }
    }

    val inlineSendController: ChatInlineSendController by lazy {
        with(deps) {
            ChatInlineSendController(
                scope = host.viewModelScope,
                ownerUserId = { host.currentUserId },
                token = { host.token },
                activeChatId = { host.activeChatId },
                updateState = { transform -> host._uiState.update(transform) },
                textProvider = host::text,
                mergeMessages = ::mergeMessageVersions,
                completions = inlineSendCompletions,
                outgoingFacade = outgoingFacade,
                onMessageSent = { chatId, preview, typeName ->
                    ChatDetailAccess.emitMessageSent(chatId, preview, typeName)
                },
                sessionExpiredRes = R.string.error_session_expired,
                sendFailureText = { kind -> host.text(sendFailureMessageResId(kind)) },
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
            )
        }
    }

    val contactCardController: ChatContactCardController by lazy {
        with(deps) {
            ChatContactCardController(
                contactCardEnabled = {
                    RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.CONTACT_CARD)
                },
                text = { message -> host.text(chatContactCardMessageResId(message)) },
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                sendMessage = { cardContent -> host.sendMessage(forceText = cardContent) },
            )
        }
    }

    val aiOperationsController: ChatAiOperationsController by lazy {
        with(deps) {
            ChatAiOperationsController(
                scope = host.viewModelScope,
                updateState = { transform -> host._uiState.update(transform) },
                activeChatId = { host.activeChatId },
                currentOwnerUserId = { CurrentSession.ownerUserId() },
                sessionMayContinue = { ownerUserId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId)
                },
                observeOperations = { ownerUserId, chatId ->
                    aiOperationRepo.observeActionable(ownerUserId, chatId).map { operations ->
                        operations.map { operation ->
                            AiOperationRecord(
                                id = operation.id,
                                type = operation.type,
                                state = operation.state,
                                attempts = operation.attempts,
                                lastErrorCode = operation.lastErrorCode,
                            )
                        }
                    }
                },
                recoverInterrupted = { ownerUserId, chatId ->
                    aiOperationRepo.recoverInterrupted(ownerUserId, chatId)
                },
                pruneTerminalOperations = { aiOperationRepo.pruneTerminal() },
                pruneSummariesOlderThan = { before -> aiSummaryRepo.pruneOlderThan(before) },
                pruneCompletedTasksOlderThan = { before -> aiTaskRepo.pruneCompletedOlderThan(before) },
                commitMessageResult = { operationId, message ->
                    aiMessageResultStore.commit(operationId, message)
                },
                aiAutoRetryJobs = aiBookkeeping.aiAutoRetryJobs,
                aiAutoRetryAt = aiBookkeeping.aiAutoRetryAt,
            )
        }
    }

    val attachmentObservationController: ChatAttachmentObservationController by lazy {
        with(deps) {
            ChatAttachmentObservationController(
                scope = host.viewModelScope,
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                activeChatId = { host.activeChatId },
                mergeMessages = ::mergeMessageVersions,
                mediaStateController = mediaStateController,
                attachmentFinalizedEvents = ChatDetailAccess.attachmentFinalizedEvents,
                currentSessionGeneration = ChatDetailAccess::currentSessionGeneration,
                attachmentTransfers = ChatDetailDataAccess.observeAttachmentTransferObservations(),
                ownerUserId = { CurrentSession.ownerUserId() },
                scheduleFinalSend = { messageId, ownerUserId ->
                    AttachmentTransferScheduler.schedule(host.getApplication(), messageId, ownerUserId)
                },
            )
        }
    }

    val groupRevisionHandler: ChatGroupRevisionHandler by lazy {
        with(deps) {
            ChatGroupRevisionHandler(
                ownerUserId = { host.currentUserId },
                activeChatId = { host.activeChatId },
                currentState = host._uiState::value,
                updateState = { transform -> host._uiState.update(transform) },
                text = { message -> host.text(chatGroupRevisionTextResId(message)) },
                sessionMayContinue = { userId ->
                    BackgroundSessionGate.mayContinue(expectedUserId = userId)
                },
                cleanupSessionFor = { ownerUserId ->
                    com.maodouchat.conversation.conversationLocalCleanupSession(ownerUserId)
                },
                ioDispatcher = Dispatchers.IO,
                logWarning = { message, error -> android.util.Log.w("ChatDetailViewModel", message, error) },
                conversationLocalStateCoordinator = conversationLocalStateCoordinator,
                clearRemoteTyping = realtimeController::clearRemoteTyping,
                semanticSearchGate = aiBookkeeping.semanticSearchGate,
                aiRewriteGate = aiBookkeeping.aiRewriteGate,
                aiReplyGate = aiBookkeeping.aiReplyGate,
                groupAiGate = aiBookkeeping.groupAiGate,
                manualSummaryGate = aiBookkeeping.manualSummaryGate,
                semanticSearchJob = { aiBookkeeping.semanticSearchJob },
                aiRewriteStreamJob = { aiBookkeeping.aiRewriteStreamJob },
                aiReplyStreamJob = { aiBookkeeping.aiReplyStreamJob },
                groupAiJob = { aiBookkeeping.groupAiJob },
                manualSummaryJob = { aiBookkeeping.manualSummaryJob },
                unreadSummaryJob = { aiBookkeeping.unreadSummaryJob },
                aiOperationJobs = aiBookkeeping.aiOperationJobs,
                aiAutoRetryJobs = aiBookkeeping.aiAutoRetryJobs,
                aiAutoRetryAt = aiBookkeeping.aiAutoRetryAt,
                groupMessagingCoordinator = groupMessagingCoordinator,
                reloadChat = host::loadChat,
                refreshMyMemberRole = host::refreshMyMemberRole,
            )
        }
    }

    val scheduledMessageController: ScheduledMessageController by lazy {
        with(deps) {
            ScheduledMessageController(
                chatScheduleController = chatScheduleController,
                uiState = host._uiState,
                textProvider = { message, args -> host.text(scheduledMessageResId(message), *args) },
                session = { CurrentSession.snapshot() },
                activeChatId = { host.activeChatId },
                chatId = host.chatId,
                clearDraft = { host.clearDraft() },
                sendMessage = { forceText, onDurableCommit, onDurableFailure ->
                    host.sendMessage(
                        forceText = forceText,
                        onDurableCommit = onDurableCommit,
                        onDurableFailure = onDurableFailure,
                    )
                },
            )
        }
    }

    val chatReminderController: ChatReminderController by lazy {
        with(deps) {
            ChatReminderController(
                chatScheduleController = chatScheduleController,
                uiState = host._uiState,
                text = { message, args -> host.text(chatReminderMessageResId(message), *args) },
                relativeTimeText = ::reminderRelativeTimeText,
                activeChatId = { host.activeChatId },
                chatId = host.chatId,
            )
        }
    }
}

internal val ChatDetailDeps.messageMutationController: ChatMessageMutationController
    get() = messaging.messageMutationController

internal val ChatDetailDeps.composerSendController: ChatComposerSendController
    get() = messaging.composerSendController

internal val ChatDetailDeps.inlineSendController: ChatInlineSendController
    get() = messaging.inlineSendController

internal val ChatDetailDeps.contactCardController: ChatContactCardController
    get() = messaging.contactCardController

internal val ChatDetailDeps.aiOperationsController: ChatAiOperationsController
    get() = messaging.aiOperationsController

internal val ChatDetailDeps.attachmentObservationController: ChatAttachmentObservationController
    get() = messaging.attachmentObservationController

internal val ChatDetailDeps.groupRevisionHandler: ChatGroupRevisionHandler
    get() = messaging.groupRevisionHandler

internal val ChatDetailDeps.scheduledMessageController: ScheduledMessageController
    get() = messaging.scheduledMessageController

internal val ChatDetailDeps.chatReminderController: ChatReminderController
    get() = messaging.chatReminderController
