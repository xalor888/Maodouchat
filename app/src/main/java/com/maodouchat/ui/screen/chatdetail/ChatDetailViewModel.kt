package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import com.maodouchat.core.model.CallType
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageReminder
import com.maodouchat.data.repository.ContactNetworkRepository
import com.maodouchat.domain.messaging.ChannelViewTracker
import com.maodouchat.domain.messaging.ChatExportFormat
import com.maodouchat.domain.messaging.ChatExportProgress
import com.maodouchat.domain.messaging.ChatExportScope
import com.maodouchat.session.CurrentSession
import com.maodouchat.watermark.WatermarkInspection
import java.io.Writer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ChatDetailViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    internal val chatId: String = savedStateHandle.get<String>("chatId").orEmpty()
    @Volatile internal var activeChatId: String = chatId
    internal fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    /** 复数串助手（ViewModel 非 Compose 路径）。 */
    internal fun quantityText(id: Int, quantity: Int, vararg args: Any): String =
        getApplication<Application>().resources.getQuantityString(id, quantity, *args)

    @Volatile internal var hasUserEditedInput = false
    internal val currentUserId: String get() = CurrentSession.snapshot().userId ?: "me"
    internal val token: String get() = CurrentSession.snapshot().token ?: ""

    internal val _uiState = MutableStateFlow(ChatDetailUiState())
    val uiState: StateFlow<ChatDetailUiState> = _uiState.asStateFlow()
    internal val _watermarkBadges = MutableStateFlow<Map<String, WatermarkInspection>>(emptyMap())
    internal val watermarkBadges: StateFlow<Map<String, WatermarkInspection>> = _watermarkBadges.asStateFlow()
    /**
     * G328c 装配已搬到 [ChatDetailDeps]。注意：必须声明在 `_uiState` 之后：Deps 构造要读 `host._uiState`，
     * 声明顺序在前会读到 null → 真机打开任一聊天即崩（NPE: Parameter specified as non-null is null）。
     */
    internal val deps = ChatDetailDeps(application, host = this)

    internal val channelViewTracker = ChannelViewTracker { targetChatId, messageId ->
        ContactNetworkRepository().recordChannelView(
            chatId = targetChatId,
            messageId = messageId,
        )
    }

    init {
        val navigationMessageId = savedStateHandle.get<String>("messageId")?.takeIf(String::isNotBlank)
        val navigationTopicId = savedStateHandle.get<String>("topicId")?.takeIf(String::isNotBlank)
        initializeChatDetailSession(savedStateHandle, navigationMessageId, navigationTopicId)
    }

    fun markVoiceMessagePlayed(messageId: String) = deps.voicePlaybackReporter.markVoiceMessagePlayed(messageId)

    /** 8.52 UX：初次加载失败后手动重试（UI 错误空态的重试按钮）。 */
    fun reloadChat() = deps.messageLoadingController.reloadChat()

    fun loadOlderMessages() = deps.messageLoadingController.loadOlderMessages()

    fun jumpToDate(dayStartMillis: Long) = deps.chatJumpController.jumpToDate(dayStartMillis)

    fun togglePinMessage(messageId: String) = deps.pinStarController.togglePinMessage(messageId)

    fun jumpToPinnedMessage(messageId: String) = deps.chatJumpController.jumpToPinnedMessage(messageId)

    fun jumpToMessage(messageId: String) = deps.chatJumpController.jumpToMessage(messageId)

    fun togglePinMessages(messageIds: List<String>, shouldPin: Boolean) =
        deps.pinStarController.togglePinMessages(messageIds, shouldPin)

    fun sendContactCard(targetUserId: String, displayName: String) =
        deps.contactCardController.sendContactCard(targetUserId, displayName)

    fun toggleChatMarkedUnread() = deps.chatSettingToggleController.toggleChatMarkedUnread()

    fun toggleChatPinned() = deps.chatSettingToggleController.toggleChatPinned()

    fun onInputChange(text: String) = applyComposerInputChange(text)

    fun sendNudge() = deps.nudgeSender.sendNudge()

    fun retrySendMessage(messageId: String) = deps.retrySender.retrySendMessage(messageId)

    internal fun deleteMessage(messageId: String) = deps.messageMutationController.deleteMessage(messageId)

    fun deleteMessagesBatch(messageIds: List<String>) =
        deps.messageMutationController.deleteMessagesBatch(messageIds)

    fun revokeMessage(messageId: String) = deps.messageMutationController.revokeMessage(messageId)

    fun editTextMessage(messageId: String, newText: String) =
        deps.messageMutationController.editTextMessage(messageId, newText)

    fun setMessageReaction(messageId: String, emoji: String) =
        deps.messageMutationController.setMessageReaction(messageId, emoji)

    fun toggleStarMessage(messageId: String) = deps.pinStarController.toggleStarMessage(messageId)

    fun toggleStarMessagesBatch(messageIds: List<String>, shouldStar: Boolean) =
        deps.pinStarController.toggleStarMessagesBatch(messageIds, shouldStar)

    fun loadReadReceipts(messageId: String) = deps.readReceiptCoordinator.loadDetails(messageId)

    fun clearReadReceipts() = deps.readReceiptCoordinator.clear()

    fun blockContact() = deps.moderationController.blockContact()

    fun unblockContact() = deps.moderationController.unblockContact()

    fun reportContact(reason: String, description: String? = null) =
        deps.moderationController.reportContact(reason, description)

    fun reportMessage(messageId: String, reason: String, description: String? = null) =
        deps.moderationController.reportMessage(messageId, reason, description)

    fun loadGroupCandidates() = deps.botGroupActionController.loadGroupCandidates()

    fun renameGroup(newName: String) = deps.botGroupActionController.renameGroup(newName)

    fun removeGroupMember(userId: String) = deps.botGroupActionController.removeGroupMember(userId)

    fun refreshScheduledMessages() = deps.scheduledMessageController.refreshScheduledMessages()
    fun clearScheduledInfo() = deps.scheduledMessageController.clearScheduledInfo()
    fun scheduleMessage(delayMs: Long) = deps.scheduledMessageController.scheduleMessage(delayMs)
    fun scheduleMessageAt(sendAtMillis: Long, repeatIntervalMs: Long = 0L, repeatCount: Int = 0, weekdaysOnly: Boolean = false) =
        deps.scheduledMessageController.scheduleMessageAt(sendAtMillis, repeatIntervalMs, repeatCount, weekdaysOnly)
    fun scheduleMessageRepeat(intervalMs: Long, repeatCount: Int = 0, weekdaysOnly: Boolean = false) =
        deps.scheduledMessageController.scheduleMessageRepeat(intervalMs, repeatCount, weekdaysOnly)
    fun cancelScheduledMessage(id: String) = deps.scheduledMessageController.cancelScheduledMessage(id)
    fun sendScheduledNow(id: String) = deps.scheduledMessageController.sendScheduledNow(id)
    fun cancelAllScheduledMessages() = deps.scheduledMessageController.cancelAllScheduledMessages()
    fun rescheduleScheduledMessage(id: String, delayMs: Long, newText: String? = null) =
        deps.scheduledMessageController.rescheduleScheduledMessage(id, delayMs, newText)
    fun rescheduleScheduledMessageAt(id: String, sendAtMillis: Long, newText: String? = null) =
        deps.scheduledMessageController.rescheduleScheduledMessageAt(id, sendAtMillis, newText)

    fun scheduleMessageReminder(message: Message, remindAtMillis: Long) =
        deps.chatReminderController.scheduleMessageReminder(message, remindAtMillis)
    fun listRemindersForChat(chatId: String): List<MessageReminder> =
        deps.chatReminderController.listRemindersForChat(chatId)
    fun cancelReminder(reminderId: String) = deps.chatReminderController.cancelReminder(reminderId)
    fun clearRemindersForChat(chatId: String) = deps.chatReminderController.clearRemindersForChat(chatId)

    val exportProgress: StateFlow<ChatExportProgress>
        get() = deps.chatExportController.exportProgress

    fun exportChatHistory() = deps.chatExportController.exportChatHistory()
    fun exportChatToSaf(
        format: ChatExportFormat,
        scopeLimit: ChatExportScope,
        expectedChatId: String,
        expectedOwnerId: String,
        openWriter: () -> Writer?,
        deleteAbandonedOutput: () -> Unit = {},
    ) = deps.chatExportController.exportChatToSink(
        format = format,
        scopeLimit = scopeLimit,
        expectedChatId = expectedChatId,
        expectedOwnerId = expectedOwnerId,
        openWriter = openWriter,
        deleteAbandonedOutput = deleteAbandonedOutput,
    )
    fun cancelChatExport(userInitiated: Boolean = true) =
        deps.chatExportController.cancelExport(userInitiated = userInitiated)
    fun clearExportInfo() = deps.chatExportController.clearExportInfo()

    fun inviteFirstOwnedBot() = deps.botGroupActionController.inviteFirstOwnedBot()

    fun inviteBot(botId: String) = deps.botGroupActionController.inviteBot(botId)

    fun notifyLocalCaptureDetected(message: String) = deps.chatCaptureAlertController.notifyLocalCaptureDetected(message)

    fun startGroupCallFromChat(
        callType: CallType,
        selectedMemberIds: Set<String>? = null
    ) = deps.groupCallController.startGroupCallFromChat(callType, selectedMemberIds)

    fun showSafetyCodeDialog() = deps.identityVerificationController.showSafetyCodeDialog()
    fun dismissSafetyCodeDialog() = deps.identityVerificationController.dismissSafetyCodeDialog()
    fun verifyAndTrustIdentity(deviceId: Int? = null) = deps.identityVerificationController.verifyAndTrustIdentity(deviceId)

    fun toggleSilentSend() = deps.composerSendController.toggleSilentSend()

    fun requestOpenFile(messageId: String) = deps.fileTransferController.requestOpenFile(messageId)

    fun requestMediaAttachment(messageId: String) = deps.fileTransferController.requestMediaAttachment(messageId)

    fun consumeFileReadyToOpen() = deps.fileTransferController.consumeFileReadyToOpen()

    fun pauseFileTransfer(messageId: String) = deps.fileTransferController.pauseFileTransfer(messageId)

    fun resumeFileTransfer(messageId: String) = deps.fileTransferController.resumeFileTransfer(messageId)

    fun cancelFileTransfer(messageId: String) = deps.fileTransferController.cancelFileTransfer(messageId)

    fun retryAllAttachmentTransfers() = deps.fileTransferController.retryAllAttachmentTransfers()

    fun cancelAllAttachmentTransfers() = deps.fileTransferController.cancelAllAttachmentTransfers()

    fun clearChatLockInfo() {
        _uiState.update { it.copy(chatLockInfoMessage = null) }
    }

    fun clearSecretChatInfo() {
        _uiState.update { it.copy(secretChatInfoMessage = null) }
    }

    fun clearErrorMessage() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearInfoMessage() {
        _uiState.update { it.copy(infoMessage = null) }
    }

    companion object {
        /** 试听占用的伪 messageId，避免与真实消息播放冲突。 */
        const val VOICE_PREVIEW_MESSAGE_ID: String = "__voice_preview__"
    }

    override fun onCleared() {
        deps.chatExportController.cancelExport(userInitiated = false)
        deps.sessionTeardownController.onCleared()
    }
}
