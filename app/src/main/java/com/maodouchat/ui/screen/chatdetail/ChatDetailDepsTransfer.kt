package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.attachment.AttachmentTransferSummaryRepository
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.domain.messaging.ChatExportController
import com.maodouchat.domain.messaging.ChatFileTransferController
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.ChatExport
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.flow.update

internal class ChatDetailDepsTransfer(
    private val deps: ChatDetailDeps,
) {
    val chatExportController: ChatExportController by lazy {
        with(deps) {
            ChatExportController(
                getRecentMessages = messageRepo::getRecentMessages,
                uiState = host._uiState,
                textProvider = { key, args -> host.text(chatExportTextResId(key), *args) },
                scope = host.viewModelScope,
                ioDispatcher = kotlinx.coroutines.Dispatchers.IO,
                exportEnabled = { RuntimeFlags.isEnabled(application, RuntimeFlags.CHAT_EXPORT) },
                currentUserId = { CurrentSession.snapshot().userId },
                sessionToken = { CurrentSession.snapshot().token },
                sessionMayContinue = { userId -> BackgroundSessionGate.mayContinue(expectedUserId = userId) },
                secretChatCapabilities = SecretChatCapabilities::forChatOrNull,
                maxMessages = ChatExport.MAX_MESSAGES,
                formatVersion = ChatExport.FORMAT_VERSION,
                writeExportFile = { fileName, chatName, ownerId, messages, resolveSenderName, isCancelled ->
                    ChatExport.writeStream(
                        application,
                        fileName,
                        chatName,
                        ownerId,
                        messages,
                        resolveSenderName,
                        isCancelled = isCancelled,
                    )
                },
                shareExportFile = { file, title -> ChatExport.share(application, file, title) },
            )
        }
    }

    val fileTransferController: ChatFileTransferController by lazy {
        with(deps) {
            ChatFileTransferController(
                uiState = host._uiState,
                scope = host.viewModelScope,
                applicationScope = ChatDetailAccess.applicationScope,
                activeChatId = { host.activeChatId },
                mediaStateController = mediaStateController,
                attachmentIntentController = attachmentIntentController,
                attachmentPreparationJobs = attachmentPreparationJobs,
                text = { key -> host.text(fileTransferTextResId(key)) },
                ensureLocalAttachment = host::ensureLocalAttachment,
                retryAllTransfers = { chatId -> AttachmentTransferSummaryRepository.retryAll(chatId) },
                cancelAllTransfers = { chatId -> AttachmentTransferSummaryRepository.cancelAll(chatId) },
                isReadableLocalUri = { uri -> MediaCache.isReadableLocalUri(application, uri) },
                releasePersistableReadPermission = { uri ->
                    MediaCache.releasePersistableReadPermission(application, uri)
                },
                deleteCachedMediaForMessage = { messageId ->
                    MediaCache.deleteCachedMediaForMessage(application, messageId)
                },
                updateMessageStatus = messageRepo::updateMessageStatus,
                deleteMessage = messageRepo::deleteMessage,
                currentUserId = { host.currentUserId },
                cleanupAttachmentTransfer = { messageId, ownerUserId ->
                    val dao = ChatDetailDataAccess.attachmentTransferDao()
                    dao.get(messageId, ownerUserId = ownerUserId)?.let { transfer ->
                        transfer.encryptedPath.takeIf { it.isNotBlank() }?.let { path ->
                            runCatching { java.io.File(path).delete() }
                        }
                        dao.delete(messageId, ownerUserId = ownerUserId)
                    }
                },
                logWarning = { message, error ->
                    android.util.Log.w("ChatDetailFileTransferController", message, error)
                },
            )
        }
    }
}

internal val ChatDetailDeps.chatExportController: ChatExportController
    get() = transfer.chatExportController

internal val ChatDetailDeps.fileTransferController: ChatFileTransferController
    get() = transfer.fileTransferController
