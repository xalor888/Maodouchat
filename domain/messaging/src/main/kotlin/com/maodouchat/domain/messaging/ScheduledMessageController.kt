package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatScheduleCommand
import com.maodouchat.core.model.ChatScheduleController
import com.maodouchat.core.model.ChatScheduleImmediateOutcome
import com.maodouchat.core.model.ChatScheduleMutationOutcome
import com.maodouchat.core.model.ChatScheduleRejection
import com.maodouchat.core.model.ScheduledMessagePolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.maodouchat.core.model.ChatDetailUiState

/**
 * 定时发送控制器。从 ChatDetailViewModel 抽出；「立即发送」通过 [sendMessage] 端口回调
 * 复用普通消息发送路径（不另建加密链路），只依赖注入的 schedule 控制器 / uiState / text。
 *
 * 公开方法保持在调用线程立即返回：底层 schedule 后端是同步阻塞接口（Room 阻塞 DAO），
 * 必须整体挪到 [scope] 的 [ioDispatcher] 上执行，禁止让 UI 线程等 DB。
 * 所有变更经 [mutationMutex] 串行化，保证「读当前输入 → 排队 → 回写 UI」不会并发穿插。
 */
class ScheduledMessageController(
    private val chatScheduleController: ChatScheduleController,
    private val uiState: MutableStateFlow<ChatDetailUiState>,
    private val textProvider: (ScheduledMessageText, Array<out Any>) -> String,
    private val session: () -> SessionSnapshot,
    private val activeChatId: () -> String,
    private val chatId: String,
    private val clearDraft: () -> Unit,
    private val sendMessage: (forceText: String?, onDurableCommit: (() -> Unit)?, onDurableFailure: (() -> Unit)?) -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) {
    private val mutationMutex = Mutex()

    private fun text(message: ScheduledMessageText, vararg args: Any): String =
        textProvider(message, args)

    private fun submit(block: suspend () -> Unit) {
        scope.launch { mutationMutex.withLock { block() } }
    }

    fun refreshScheduledMessages() {
        submit { refreshScheduledMessagesLocked() }
    }

    private fun refreshScheduledMessagesLocked() {
        val chat = activeChatId().ifBlank { chatId }
        uiState.update { it.copy(scheduledMessages = chatScheduleController.listScheduled(chat)) }
    }

    fun clearScheduledInfo() {
        uiState.update { it.copy(scheduledInfoMessage = null) }
    }

    /** 将当前输入排队为定时发送（1:1 与群聊纯文本）。成功后清空输入框。 */
    fun scheduleMessage(delayMs: Long) {
        submit {
            scheduleMessageAtLocked(
                System.currentTimeMillis() + delayMs.coerceAtLeast(ScheduledMessagePolicy.MIN_DELAY_MS),
            )
        }
    }

    /** 按绝对时间排队定时发送（会 clamp 到策略允许窗口）。 */
    fun scheduleMessageAt(sendAtMillis: Long, repeatIntervalMs: Long = 0L, repeatCount: Int = 0, weekdaysOnly: Boolean = false) {
        submit { scheduleMessageAtLocked(sendAtMillis, repeatIntervalMs, repeatCount, weekdaysOnly) }
    }

    private fun scheduleMessageAtLocked(
        sendAtMillis: Long,
        repeatIntervalMs: Long = 0L,
        repeatCount: Int = 0,
        weekdaysOnly: Boolean = false,
    ) {
        val state = uiState.value
        val targetChatId = activeChatId().ifBlank { chatId }
        when (val result = chatScheduleController.queue(
            ChatScheduleCommand(
                chatId = targetChatId,
                peerUserId = state.contact.id,
                text = state.inputText.trim(),
                isGroup = state.chat?.isGroup == true,
                sessionAvailable = !session().userId.isNullOrBlank(),
                blocked = state.isContactBlocked,
                sendAtMillis = sendAtMillis,
                repeatIntervalMs = repeatIntervalMs,
                repeatCount = repeatCount,
                weekdaysOnly = weekdaysOnly,
            ),
        )) {
            is ChatScheduleMutationOutcome.Applied -> {
                clearDraft()
                uiState.update {
                    it.copy(
                        inputText = "",
                        scheduledMessages = result.scheduledMessages,
                        scheduledInfoMessage = text(
                            ScheduledMessageText.QUEUED_AT,
                            formatScheduleTimeHint(requireNotNull(result.effectiveAtMillis)),
                        ),
                    )
                }
            }
            is ChatScheduleMutationOutcome.Rejected -> projectScheduleQueueRejection(result.reason)
        }
    }

    /** 重复定时发送（首次在间隔后，此后每间隔自动重发）。可限制重复次数（0=不限）、可仅工作日。 */
    fun scheduleMessageRepeat(intervalMs: Long, repeatCount: Int = 0, weekdaysOnly: Boolean = false) {
        if (intervalMs <= 0) return
        submit {
            scheduleMessageAtLocked(
                System.currentTimeMillis() + intervalMs.coerceAtLeast(ScheduledMessagePolicy.MIN_DELAY_MS),
                repeatIntervalMs = intervalMs,
                repeatCount = repeatCount,
                weekdaysOnly = weekdaysOnly,
            )
        }
    }

    fun cancelScheduledMessage(id: String) {
        submit { cancelScheduledMessageLocked(id) }
    }

    private fun cancelScheduledMessageLocked(id: String) {
        val targetChatId = activeChatId().ifBlank { chatId }
        when (val result = chatScheduleController.cancel(targetChatId, id)) {
            is ChatScheduleMutationOutcome.Applied -> {
                uiState.update {
                    it.copy(
                        scheduledMessages = result.scheduledMessages,
                        scheduledInfoMessage = text(ScheduledMessageText.CANCELLED),
                    )
                }
            }
            is ChatScheduleMutationOutcome.Rejected -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED))
            }
        }
    }

    /** 定时消息立即发送（取消定时，按普通消息全加密路径发送，不扰动输入框草稿）。 */
    fun sendScheduledNow(id: String) {
        submit { sendScheduledNowLocked(id) }
    }

    private fun sendScheduledNowLocked(id: String) {
        when (val result = chatScheduleController.beginImmediateSend(id)) {
            is ChatScheduleImmediateOutcome.Ready -> {
                val scheduleOwnerUserId = result.item.ownerUserId
                val accepted = sendMessage(
                    result.item.text,
                    {
                        chatScheduleController.completeImmediateSend(scheduleOwnerUserId, id)
                        if (session().userId.orEmpty() == scheduleOwnerUserId) {
                            refreshScheduledMessagesLocked()
                            uiState.update { it.copy(scheduledInfoMessage = text(ScheduledMessageText.SENT_NOW)) }
                        }
                    },
                    {
                        chatScheduleController.restoreImmediateSend(scheduleOwnerUserId, id)
                        if (session().userId.orEmpty() == scheduleOwnerUserId) {
                            refreshScheduledMessagesLocked()
                        }
                    },
                )
                if (!accepted) {
                    chatScheduleController.restoreImmediateSend(scheduleOwnerUserId, id)
                    refreshScheduledMessagesLocked()
                    uiState.update { it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED)) }
                }
            }
            is ChatScheduleImmediateOutcome.Rejected -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED))
            }
        }
    }

    /** 取消本会话全部定时消息。 */
    fun cancelAllScheduledMessages() {
        submit { cancelAllScheduledMessagesLocked() }
    }

    private fun cancelAllScheduledMessagesLocked() {
        val targetChatId = activeChatId().ifBlank { chatId }
        if (targetChatId.isBlank()) return
        when (val result = chatScheduleController.cancelAll(targetChatId)) {
            is ChatScheduleMutationOutcome.Applied -> {
                uiState.update {
                    it.copy(
                        scheduledMessages = result.scheduledMessages,
                        scheduledInfoMessage = text(ScheduledMessageText.CANCELLED_ALL),
                    )
                }
            }
            is ChatScheduleMutationOutcome.Rejected -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED))
            }
        }
    }

    /** 改期已排队的定时消息（可选改文案）。 */
    fun rescheduleScheduledMessage(id: String, delayMs: Long, newText: String? = null) {
        submit {
            rescheduleScheduledMessageAtLocked(
                id = id,
                sendAtMillis = System.currentTimeMillis() + delayMs.coerceAtLeast(ScheduledMessagePolicy.MIN_DELAY_MS),
                newText = newText,
            )
        }
    }

    fun rescheduleScheduledMessageAt(id: String, sendAtMillis: Long, newText: String? = null) {
        submit { rescheduleScheduledMessageAtLocked(id, sendAtMillis, newText) }
    }

    private fun rescheduleScheduledMessageAtLocked(id: String, sendAtMillis: Long, newText: String? = null) {
        val targetChatId = activeChatId().ifBlank { chatId }
        when (val result = chatScheduleController.reschedule(targetChatId, id, sendAtMillis, newText)) {
            is ChatScheduleMutationOutcome.Applied -> {
                uiState.update {
                    it.copy(
                        scheduledMessages = result.scheduledMessages,
                        scheduledInfoMessage = text(
                            ScheduledMessageText.RESCHEDULED,
                            formatScheduleTimeHint(requireNotNull(result.effectiveAtMillis)),
                        ),
                    )
                }
            }
            is ChatScheduleMutationOutcome.Rejected -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED))
            }
        }
    }

    private fun projectScheduleQueueRejection(reason: ChatScheduleRejection) {
        when (reason) {
            ChatScheduleRejection.INVALID_REQUEST -> Unit
            ChatScheduleRejection.DISABLED -> uiState.update {
                it.copy(groupEncryptionWarning = text(ScheduledMessageText.DISABLED))
            }
            ChatScheduleRejection.SESSION_MISSING -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.SESSION_EXPIRED))
            }
            ChatScheduleRejection.BLOCKED -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.BLOCKED, it.contact.displayName))
            }
            ChatScheduleRejection.LIMIT_REACHED -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.LIMIT_REACHED))
            }
            ChatScheduleRejection.NOT_FOUND,
            ChatScheduleRejection.STORAGE -> uiState.update {
                it.copy(scheduledInfoMessage = text(ScheduledMessageText.FAILED))
            }
        }
    }

    private fun formatScheduleTimeHint(millis: Long): String =
        ChatDateDisplay.formatMonthDayTime(millis, java.util.Locale.getDefault())
}
