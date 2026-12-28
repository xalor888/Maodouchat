package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.core.model.ChatScheduleController
import com.maodouchat.core.model.ConversationScheduleCoordinator
import com.maodouchat.core.model.truncatedSenderId
import com.maodouchat.domain.conversation.ChatCaptureAlertController
import com.maodouchat.domain.conversation.ChatContactCardController
import com.maodouchat.domain.conversation.ChatJumpController
import com.maodouchat.domain.conversation.ChatPinStarController
import com.maodouchat.domain.conversation.ChatReminderController
import com.maodouchat.domain.conversation.ChatSettingToggleController
import com.maodouchat.domain.messaging.AiOperationRecord
import com.maodouchat.domain.messaging.ChatAiOperationsController
import com.maodouchat.domain.messaging.ChatExportController
import com.maodouchat.domain.messaging.ChatExportText
import com.maodouchat.domain.messaging.ScheduledMessageController
import com.maodouchat.scheduling.AndroidConversationScheduleBackend
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.ChatExport
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class ChatDetailConversationDeps(
    application: Application,
    host: ChatDetailViewModel,
    core: ChatDetailCoreDeps,
) {
    internal val conversationScheduleCoordinator = ConversationScheduleCoordinator(
        ownerUserId = { CurrentSession.ownerUserId() },
        backend = AndroidConversationScheduleBackend(application),
    )

    internal val chatScheduleController = ChatScheduleController(
        coordinator = conversationScheduleCoordinator,
        scheduledMessagesEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.SCHEDULED_MESSAGES) },
    )

    internal val conversationLocalStateCoordinator = ChatDetailAccess.conversationLocalStateCoordinator(
        scheduleCoordinator = conversationScheduleCoordinator,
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
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        persistMessage = core.messageRepo::insertMessage,
        text = { message, args -> host.text(pinStarMessageResId(message), *args) },
    )

    internal val chatSettingToggleController = ChatSettingToggleController(
        scope = host.viewModelScope,
        chatPinEnabled = { RuntimeFlags.isEnabled(host.getApplication<Application>(), RuntimeFlags.CHAT_PIN) },
        sessionActive = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        liveToken = { CurrentSession.snapshot().token.orEmpty() },
        chatSettingsGateway = ChatSettingsNetworkGateway(),
        ownerUserId = { host.currentUserId },
        token = { host.token },
        chatId = { host.chatId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        featureDisabledText = { host.text(R.string.feature_disabled_by_admin) },
    )

    internal val chatJumpController = ChatJumpController(
        scope = host.viewModelScope,
        ownerUserId = { host.currentUserId },
        activeChatId = { host.activeChatId },
        chatId = { host.chatId },
        updateState = { transform -> host._uiState.update(transform) },
        text = { message -> host.text(chatJumpMessageResId(message)) },
        sessionActive = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        getFirstMessageAtOrAfter = { targetChatId, dayStart -> core.messageRepo.getFirstMessageAtOrAfter(targetChatId, dayStart)?.id },
        logWarning = { message, error -> Log.w("ChatDetailViewModel", message, error) },
        searchSelectionStateController = core.searchSelectionStateController,
    )

    internal val chatCaptureAlertController = ChatCaptureAlertController(
        activeChatId = { host.activeChatId },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        sendInlineContent = host::sendInlineContent,
        getLastPeerNotifyAt = { core.lastCapturePeerNotifyAt },
        setLastPeerNotifyAt = { core.lastCapturePeerNotifyAt = it },
        captureAlertEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.CAPTURE_ALERT) },
        currentUserLabel = { CurrentSession.snapshot().userId?.let { truncatedSenderId(it) } ?: "me" },
    )

    internal val contactCardController = ChatContactCardController(
        contactCardEnabled = { RuntimeFlags.isEnabled(host.getApplication(), RuntimeFlags.CONTACT_CARD) },
        text = { message -> host.text(chatContactCardMessageResId(message)) },
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        sendMessage = { cardContent -> host.sendMessage(forceText = cardContent) },
    )

    internal val aiOperationsController = ChatAiOperationsController(
        scope = host.viewModelScope,
        updateState = { transform -> host._uiState.update(transform) },
        activeChatId = { host.activeChatId },
        currentOwnerUserId = { CurrentSession.ownerUserId() },
        sessionMayContinue = { ownerUserId -> BackgroundSessionGate.mayContinue(expectedUserId = ownerUserId) },
        observeOperations = { ownerUserId, chatId ->
            core.aiOperationRepo.observeActionable(ownerUserId, chatId).map { operations ->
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
        recoverInterrupted = { ownerUserId, chatId -> core.aiOperationRepo.recoverInterrupted(ownerUserId, chatId) },
        pruneTerminalOperations = { core.aiOperationRepo.pruneTerminal() },
        pruneSummariesOlderThan = { before -> core.aiSummaryRepo.pruneOlderThan(before) },
        pruneCompletedTasksOlderThan = { before -> core.aiTaskRepo.pruneCompletedOlderThan(before) },
        commitMessageResult = { operationId, message -> core.aiMessageResultStore.commit(operationId, message) },
        aiAutoRetryJobs = core.aiBookkeeping.aiAutoRetryJobs,
        aiAutoRetryAt = core.aiBookkeeping.aiAutoRetryAt,
    )

    internal val scheduledMessageController = ScheduledMessageController(
        chatScheduleController = chatScheduleController,
        uiState = host._uiState,
        textProvider = { message, args -> host.text(scheduledMessageResId(message), *args) },
        session = { CurrentSession.snapshot() },
        activeChatId = { host.activeChatId },
        chatId = host.chatId,
        clearDraft = { host.clearDraft() },
        sendMessage = { forceText, onDurableCommit, onDurableFailure ->
            host.sendMessage(forceText = forceText, onDurableCommit = onDurableCommit, onDurableFailure = onDurableFailure)
        },
    )

    internal val chatReminderController = ChatReminderController(
        chatScheduleController = chatScheduleController,
        uiState = host._uiState,
        text = { message, args -> host.text(chatReminderMessageResId(message), *args) },
        relativeTimeText = ::reminderRelativeTimeText,
        activeChatId = { host.activeChatId },
        chatId = host.chatId,
    )

    internal val chatExportController = ChatExportController(
        getRecentMessages = core.messageRepo::getRecentMessages,
        uiState = host._uiState,
        textProvider = { key, args ->
            if (key == ChatExportText.EXPORT_DONE_COUNT) {
                val count = (args.firstOrNull() as? Int) ?: 0
                application.resources.getQuantityString(R.plurals.chat_export_done_count, count, count)
            } else {
                host.text(chatExportTextResId(key), *args)
            }
        },
        scope = host.viewModelScope,
        ioDispatcher = Dispatchers.IO,
        exportEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CHAT_EXPORT) },
        currentUserId = { CurrentSession.snapshot().userId },
        sessionToken = { CurrentSession.snapshot().token },
        sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
        secretChatCapabilities = SecretChatCapabilities::forChatOrNull,
        maxMessages = ChatExport.MAX_MESSAGES,
        formatVersion = ChatExport.FORMAT_VERSION,
        writeExportFile = { fileName, chatName, ownerId, messages, resolveSenderName, isCancelled ->
            ChatExport.writeStream(application, fileName, chatName, ownerId, messages, resolveSenderName, isCancelled = isCancelled)
        },
        shareExportFile = { file, title -> ChatExport.share(application, file, title) },
        formatExportTimestamp = ChatExport::formatExportTimestamp,
    )
}
