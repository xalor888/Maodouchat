package com.maodouchat.ui.screen.chatdetail

import android.net.Uri
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType

internal val ChatDetailViewModel.attachmentDownloadCoordinator
    get() = deps.attachmentDownloadCoordinator

internal val ChatDetailViewModel.attachmentIntentController
    get() = deps.attachmentIntentController

internal val ChatDetailViewModel.voiceRecorder
    get() = deps.voiceRecorder

internal val ChatDetailViewModel.recordingWaveformBuffer
    get() = deps.recordingWaveformBuffer

internal var ChatDetailViewModel.recordingMeterJob
    get() = deps.recordingMeterJob
    set(value) { deps.recordingMeterJob = value }

internal fun ChatDetailViewModel.sendEncryptedAttachment(
    uri: Uri,
    type: MessageType,
    fixedMessageId: String? = null,
    existingMessage: Message? = null,
    voiceDurationMs: Long? = existingMessage?.parsedMeta()?.voiceDurationMs,
    viewOnce: Boolean = existingMessage?.parsedMeta()?.viewOnce == true,
    spoilerMedia: Boolean = existingMessage?.parsedMeta()?.spoilerMedia == true,
) = deps.attachmentSender.sendEncryptedAttachment(
    uri,
    type,
    fixedMessageId,
    existingMessage,
    voiceDurationMs,
    viewOnce,
    spoilerMedia,
)

internal fun ChatDetailViewModel.updateFileTransferProgress(
    messageId: String,
    completed: Long,
    total: Long,
    start: Float,
    end: Float,
) = deps.fileTransferController.updateFileTransferProgress(messageId, completed, total, start, end)

internal fun ChatDetailViewModel.attachmentErrorText(error: Throwable, fallbackStringRes: Int): String =
    deps.fileTransferController.attachmentErrorText(error, text(fallbackStringRes))

internal suspend fun ChatDetailViewModel.ensureLocalAttachment(message: Message): Result<Message> =
    attachmentDownloadCoordinator.ensureLocalAttachment(message)

internal suspend fun ChatDetailViewModel.cleanupAttachmentForMessage(messageId: String) =
    deps.fileTransferController.cleanupAttachmentForMessage(messageId)
