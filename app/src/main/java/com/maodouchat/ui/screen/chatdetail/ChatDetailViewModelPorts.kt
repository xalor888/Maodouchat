package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMutationProjection
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.User
import com.maodouchat.core.model.WebSocketEvent
import com.maodouchat.domain.messaging.MessageJsonPolicy
import com.maodouchat.domain.messaging.ResolvedOutgoingChat
import kotlinx.coroutines.flow.update

internal val ChatDetailViewModel.messageRepo
    get() = deps.messageRepo

internal val ChatDetailViewModel.commandFacade
    get() = deps.commandFacade

internal val ChatDetailViewModel.chatLockRepo
    get() = deps.chatLockRepo

internal val ChatDetailViewModel.secretTtlRepo
    get() = deps.secretTtlRepo

internal val ChatDetailViewModel.messagingMutationFacade
    get() = deps.messagingMutationFacade

internal val ChatDetailViewModel.chatRepo
    get() = deps.chatRepo

internal val ChatDetailViewModel.conversationLocalStateCoordinator
    get() = deps.conversationLocalStateCoordinator

internal val ChatDetailViewModel.signalProtocol
    get() = deps.signalProtocol

internal val ChatDetailViewModel.conversationForwardCoordinator
    get() = deps.conversationForwardCoordinator

internal val ChatDetailViewModel.inlineSendCompletions
    get() = deps.inlineSendCompletions

internal val ChatDetailViewModel.searchSelectionStateController
    get() = deps.searchSelectionStateController

internal fun ChatDetailViewModel.occupySessionCipher(
    targetChatId: String = activeChatId,
    peerUserId: String? = null,
    updatePeer: Boolean = false,
) = deps.sessionCipherController.occupySessionCipher(targetChatId, peerUserId, updatePeer)

internal fun ChatDetailViewModel.currentGroupRevision(): Long? =
    _uiState.value.chat?.takeIf { it.isGroup }?.memberRevision

internal fun ChatDetailViewModel.observeLocalMessages() =
    deps.messageObservationController.observeLocalMessages()

internal fun ChatDetailViewModel.loadChat() =
    deps.messageLoadingController.loadChat()

internal suspend fun ChatDetailViewModel.refreshMyMemberRole(expectedUserId: String) =
    deps.messageLoadingController.refreshMyMemberRole(expectedUserId)

internal suspend fun ChatDetailViewModel.handleGroupRevisionChanged(event: WebSocketEvent.GroupRevisionChanged) =
    deps.groupRevisionHandler.handleGroupRevisionChanged(event)

internal fun ChatDetailViewModel.projectMessageMutation(projection: MessageMutationProjection) {
    _uiState.update { state -> deps.timelineStateController.applyMutation(state, projection) }
}

internal fun ChatDetailViewModel.sendInlineContent(content: String, type: MessageType, preview: String): String? =
    deps.inlineSendController.sendInlineContent(content, type, preview)

internal fun ChatDetailViewModel.composeContentWithMeta(text: String, meta: MessageMeta): String =
    MessageJsonPolicy.composeContentWithMeta(text, meta)

internal suspend fun ChatDetailViewModel.hydrateOutgoingChat(
    chat: Chat,
    ownerUserId: String,
    resolvedPeerId: String?,
): ResolvedOutgoingChat = deps.outgoingHydrationController.hydrateOutgoingChat(chat, ownerUserId, resolvedPeerId)

internal fun ChatDetailViewModel.sendMessage(
    replyTarget: Message? = null,
    silent: Boolean? = null,
    forceText: String? = null,
    forcedMeta: MessageMeta? = null,
    topicId: String? = null,
    onDurableCommit: (() -> Unit)? = null,
    onDurableCommitMessage: ((String) -> Unit)? = null,
    onDurableFailure: (() -> Unit)? = null,
) = deps.composerSendController.sendMessage(
    replyTarget = replyTarget,
    silent = silent,
    forceText = forceText,
    forcedMeta = forcedMeta,
    topicId = topicId,
    onDurableCommit = onDurableCommit,
    onDurableCommitMessage = onDurableCommitMessage,
    onDurableFailure = onDurableFailure,
)

internal suspend fun ChatDetailViewModel.withLocalNickname(user: User): User =
    deps.outgoingHydrationController.withLocalNickname(user)
