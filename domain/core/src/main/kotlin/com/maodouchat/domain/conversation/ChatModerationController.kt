package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ChatDetailUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 拉黑/举报：状态机与会话门禁是纯编排，网络调用走 ChatModerationGateway 端口，
// 功能开关走 moderationEnabled 端口（app 侧读 RuntimeFlags）。
class ChatModerationController(
    private val moderationGateway: ChatModerationGateway,
    private val moderationEnabled: () -> Boolean,
    private val scope: CoroutineScope,
    private val ownerUserId: () -> String,
    private val token: () -> String,
    private val activeChatId: () -> String,
    private val sessionActive: (String) -> Boolean,
    private val currentState: () -> ChatDetailUiState,
    private val updateState: ((ChatDetailUiState) -> ChatDetailUiState) -> Unit,
    private val text: (ChatModerationMessage, Array<out Any>) -> String,
) {
    fun refreshBlockState(contactId: String = currentState().contact.id) {
        val owner = ownerUserId()
        if (contactId.isBlank() || token().isBlank() || owner.isBlank()) return
        scope.launch {
            if (!sessionActive(owner)) return@launch
            moderationGateway.blockedUserIds(token()).onSuccess { blocked ->
                if (sessionActive(owner)) updateState { it.copy(isContactBlocked = contactId in blocked) }
            }
        }
    }

    fun blockContact() {
        val contactId = currentState().contact.id
        val owner = ownerUserId()
        if (contactId.isBlank() || contactId == owner) return
        if (!requireModerationEnabled()) return
        if (!requireActiveSession(owner)) return
        if (currentState().isBlockingContact) return
        runGuardedFlagAction(
            owner = owner,
            isFlagActive = { it.isBlockingContact },
            setFlag = { state, active, warning ->
                state.copy(isBlockingContact = active, groupEncryptionWarning = warning)
            },
            setFlagBeforeLaunch = false,
            clearWarningOnStart = true,
            failureMessage = ChatModerationMessage.CHAT_BLOCK_FAILED,
            onSuccessState = { state ->
                state.copy(
                    isContactBlocked = true,
                    isBlockingContact = false,
                    groupEncryptionWarning = string(ChatModerationMessage.CHAT_BLOCKED_USER_STATUS, state.contact.displayName),
                )
            },
            action = { moderationGateway.blockUser(token(), contactId) },
        )
    }

    fun unblockContact() {
        val contactId = currentState().contact.id
        val owner = ownerUserId()
        if (contactId.isBlank()) return
        if (!requireActiveSession(owner)) return
        if (currentState().isBlockingContact) return
        runGuardedFlagAction(
            owner = owner,
            isFlagActive = { it.isBlockingContact },
            setFlag = { state, active, warning ->
                state.copy(isBlockingContact = active, groupEncryptionWarning = warning)
            },
            setFlagBeforeLaunch = false,
            clearWarningOnStart = true,
            failureMessage = ChatModerationMessage.CHAT_UNBLOCK_FAILED,
            onSuccessState = { state ->
                state.copy(
                    isContactBlocked = false,
                    isBlockingContact = false,
                    groupEncryptionWarning = string(ChatModerationMessage.CHAT_UNBLOCKED_USER_STATUS, state.contact.displayName),
                )
            },
            action = { moderationGateway.unblockUser(token(), contactId) },
        )
    }

    fun reportContact(reason: String, description: String? = null) {
        val contactId = currentState().contact.id
        val owner = ownerUserId()
        if (contactId.isBlank() || contactId == owner) return
        if (!requireModerationEnabled()) return
        if (!requireActiveSession(owner)) return
        scope.launch {
            if (!sessionActive(owner)) return@launch
            moderationGateway.createReport(
                token = token(),
                targetType = "USER",
                targetId = contactId,
                chatId = activeChatId().takeIf { it.isNotBlank() },
                messageId = null,
                reason = reason,
                description = description,
            ).fold(
                onSuccess = {
                    if (sessionActive(owner)) warn(ChatModerationMessage.CHAT_REPORT_SUBMITTED)
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (sessionActive(owner)) warn(error.message ?: string(ChatModerationMessage.CHAT_REPORT_FAILED))
                },
            )
        }
    }

    fun reportMessage(messageId: String, reason: String, description: String? = null) {
        if (!requireModerationEnabled()) return
        val owner = ownerUserId()
        if (messageId.isBlank()) return
        if (!requireActiveSession(owner)) return
        if (currentState().isReporting) return
        runGuardedFlagAction(
            owner = owner,
            isFlagActive = { it.isReporting },
            setFlag = { state, active, warning ->
                state.copy(isReporting = active, groupEncryptionWarning = warning)
            },
            setFlagBeforeLaunch = true,
            clearWarningOnStart = false,
            failureMessage = ChatModerationMessage.CHAT_REPORT_FAILED,
            onSuccessState = { state ->
                state.copy(
                    isReporting = false,
                    groupEncryptionWarning = string(ChatModerationMessage.CHAT_REPORT_SUBMITTED),
                )
            },
            action = {
                moderationGateway.createReport(
                    token = token(),
                    targetType = "MESSAGE",
                    targetId = messageId,
                    chatId = activeChatId().takeIf { it.isNotBlank() },
                    messageId = messageId,
                    reason = reason,
                    description = description,
                )
            },
        )
    }

    private fun runGuardedFlagAction(
        owner: String,
        isFlagActive: (ChatDetailUiState) -> Boolean,
        setFlag: (ChatDetailUiState, Boolean, String?) -> ChatDetailUiState,
        setFlagBeforeLaunch: Boolean,
        clearWarningOnStart: Boolean,
        failureMessage: ChatModerationMessage,
        onSuccessState: (ChatDetailUiState) -> ChatDetailUiState,
        action: suspend () -> Result<Unit>,
    ) {
        if (setFlagBeforeLaunch) {
            updateState { state ->
                setFlag(state, true, if (clearWarningOnStart) null else state.groupEncryptionWarning)
            }
        }
        scope.launch {
            if (!setFlagBeforeLaunch) {
                updateState { state ->
                    setFlag(state, true, if (clearWarningOnStart) null else state.groupEncryptionWarning)
                }
            }
            try {
                if (!sessionActive(owner)) {
                    updateState { setFlag(it, false, string(failureMessage)) }
                    return@launch
                }
                action().fold(
                    onSuccess = {
                        if (sessionActive(owner)) {
                            updateState(onSuccessState)
                        } else {
                            updateState { setFlag(it, false, string(failureMessage)) }
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        updateState { setFlag(it, false, error.message ?: string(failureMessage)) }
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateState { setFlag(it, false, error.message ?: string(failureMessage)) }
            } finally {
                if (isFlagActive(currentState())) {
                    updateState { state -> setFlag(state, false, state.groupEncryptionWarning) }
                }
            }
        }
    }

    private fun requireModerationEnabled(): Boolean {
        if (moderationEnabled()) return true
        warn(ChatModerationMessage.FEATURE_DISABLED_BY_ADMIN)
        return false
    }

    private fun requireActiveSession(owner: String): Boolean {
        if (token().isNotBlank() && owner.isNotBlank()) return true
        warn(ChatModerationMessage.SESSION_EXPIRED)
        return false
    }

    private fun warn(message: ChatModerationMessage, vararg args: Any) = warn(string(message, *args))

    private fun warn(message: String) {
        updateState { it.copy(groupEncryptionWarning = message) }
    }

    private fun string(message: ChatModerationMessage, vararg args: Any): String = text(message, args)
}
