package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.attachment.AttachmentDownloadCoordinator
import com.maodouchat.attachment.AttachmentTransferScheduler
import com.maodouchat.attachment.AttachmentTransferSummaryRepository
import com.maodouchat.attachment.DefaultAttachmentIntentController
import com.maodouchat.attachment.DefaultAttachmentPreparationService
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.domain.conversation.ChatAttachmentObservationController
import com.maodouchat.domain.messaging.AttachmentIntentController
import com.maodouchat.domain.messaging.ChatFileTransferController
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
import java.io.File
import kotlinx.coroutines.flow.update

internal class ChatDetailAttachmentDeps(
    private val application: Application,
    private val host: ChatDetailViewModel,
    private val core: ChatDetailCoreDeps,
) {
    internal val attachmentDownloadCoordinator = AttachmentDownloadCoordinator(
        context = application,
        messageStore = core.messageRepo,
        isSecretChat = { message ->
            host._uiState.value.isSecretChat == true ||
                SecretChatCapabilities.forChat(message.chatId).isSecretChat
        },
        onProgress = host::updateFileTransferProgress,
        onMessageUpdated = { updated ->
            host._uiState.update { state ->
                state.copy(messages = state.messages.map { current -> if (current.id == updated.id) updated else current })
            }
        },
    )

    internal val attachmentIntentController: AttachmentIntentController by lazy {
        DefaultAttachmentIntentController(
            context = application,
            transferRepository = ChatDetailDataAccess.attachmentTransferRepository(application),
            preparationService = DefaultAttachmentPreparationService(application),
            messageStore = core.messageRepo,
            commandFacade = core.commandFacade,
            ownerUserId = { host.currentUserId },
            onProgress = { id, completed, total -> host.updateFileTransferProgress(id, completed, total, 0f, 0.35f) },
        )
    }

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
        getMessageById = core.messageRepo::getMessageById,
        persistMessage = core.messageRepo::insertMessage,
        resumeFileTransfer = host::resumeFileTransfer,
        preparationJobs = core.attachmentPreparationJobs,
        currentSessionUserId = { CurrentSession.snapshot().userId.orEmpty() },
        attachmentErrorText = host::attachmentErrorText,
        text = { id, args -> host.text(id, *args) },
    )

    internal val attachmentObservationController = ChatAttachmentObservationController(
        scope = host.viewModelScope,
        currentState = host._uiState::value,
        updateState = { transform -> host._uiState.update(transform) },
        activeChatId = { host.activeChatId },
        mergeMessages = ::mergeMessageVersions,
        mediaStateController = core.mediaStateController,
        attachmentFinalizedEvents = ChatDetailAccess.attachmentFinalizedEvents,
        currentSessionGeneration = ChatDetailAccess::currentSessionGeneration,
        attachmentTransfers = ChatDetailDataAccess.observeAttachmentTransferObservations(),
        ownerUserId = { CurrentSession.ownerUserId() },
        scheduleFinalSend = { messageId, ownerUserId ->
            AttachmentTransferScheduler.schedule(host.getApplication(), messageId, ownerUserId)
        },
    )

    internal val fileTransferController by lazy {
        ChatFileTransferController(
            uiState = host._uiState,
            scope = host.viewModelScope,
            applicationScope = ChatDetailAccess.applicationScope,
            activeChatId = { host.activeChatId },
            mediaStateController = core.mediaStateController,
            attachmentIntentController = attachmentIntentController,
            attachmentPreparationJobs = core.attachmentPreparationJobs,
            text = { key -> host.text(fileTransferTextResId(key)) },
            ensureLocalAttachment = host::ensureLocalAttachment,
            retryAllTransfers = { chatId -> AttachmentTransferSummaryRepository.retryAll(chatId) },
            cancelAllTransfers = { chatId -> AttachmentTransferSummaryRepository.cancelAll(chatId) },
            isReadableLocalUri = { uri -> MediaCache.isReadableLocalUri(application, uri) },
            releasePersistableReadPermission = { uri -> MediaCache.releasePersistableReadPermission(application, uri) },
            deleteCachedMediaForMessage = { messageId -> MediaCache.deleteCachedMediaForMessage(application, messageId) },
            updateMessageStatus = core.messageRepo::updateMessageStatus,
            deleteMessage = core.messageRepo::deleteMessage,
            currentUserId = { host.currentUserId },
            cleanupAttachmentTransfer = { messageId, ownerUserId ->
                val dao = ChatDetailDataAccess.attachmentTransferDao()
                dao.get(messageId, ownerUserId = ownerUserId)?.let { transfer ->
                    transfer.encryptedPath.takeIf { it.isNotBlank() }?.let { path -> runCatching { File(path).delete() } }
                    dao.delete(messageId, ownerUserId = ownerUserId)
                }
            },
            logWarning = { message, error -> Log.w("ChatDetailFileTransferController", message, error) },
        )
    }
}
