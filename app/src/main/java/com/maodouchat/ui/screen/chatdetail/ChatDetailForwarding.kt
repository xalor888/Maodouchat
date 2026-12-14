package com.maodouchat.ui.screen.chatdetail

import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ForwardFailureReason
import com.maodouchat.domain.messaging.ForwardRequest
import com.maodouchat.domain.messaging.ForwardTargetResult
import com.maodouchat.domain.messaging.DefaultConversationForwardCoordinator
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.domain.messaging.RELIABLE_ATTACHMENT_TYPES
import java.util.UUID

fun ChatDetailViewModel.loadForwardTargets() {
    viewModelScope.launch {
        try {
            val targets = withContext(Dispatchers.IO) {
                conversationForwardCoordinator.loadTargets(activeChatId)
            }
            _uiState.update { it.copy(forwardTargets = targets) }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            _uiState.update {
                it.copy(
                    groupEncryptionWarning = userFacingErrorCopy(
                        error,
                        text(R.string.chat_refresh_failed_cached),
                    ),
                )
            }
        }
    }
}

fun ChatDetailViewModel.forwardMessage(message: Message, targetChatId: String) {
    forwardMessagesBatch(listOf(message), listOf(targetChatId), null)
}

/**
 * 批量转发的用户提示。
 *
 * `forwardResultWarningKind` 把「部分失败」压成 `REFRESH_FAILED_CACHED`，在转发表里就是
 * 「聊天列表刷新失败」——与用户刚做的动作无关；而 coordinator 整体抛异常时结果集为空，
 * 原逻辑会落到 `FORWARDED`（「已转发」），等于把失败报成成功。这里保留每种优先级，
 * 只为「有失败但无专门原因」与「部分成功」给出真实文案。
 */
internal sealed interface ForwardBatchOutcome {
    data object Forwarded : ForwardBatchOutcome
    data object SecretBlocked : ForwardBatchOutcome
    data object AttachmentFailed : ForwardBatchOutcome
    data object Failed : ForwardBatchOutcome
    data class Partial(val successCount: Int, val failedCount: Int) : ForwardBatchOutcome
}

/** 结果集为空（coordinator 整体抛错）也按「失败」报，绝不能落到「已转发」。 */
internal fun forwardBatchOutcome(
    allResults: List<ForwardTargetResult>,
    hasReliableAttachment: Boolean,
): ForwardBatchOutcome {
    if (allResults.isEmpty()) return ForwardBatchOutcome.Failed
    val successCount = allResults.count { it.success }
    val failedCount = allResults.size - successCount
    if (failedCount == 0) return ForwardBatchOutcome.Forwarded
    if (allResults.any { it.reason == ForwardFailureReason.PIN_LOCKED }) {
        return ForwardBatchOutcome.SecretBlocked
    }
    if (allResults.any { it.reason == ForwardFailureReason.FORBIDDEN }) {
        return ForwardBatchOutcome.SecretBlocked
    }
    if (hasReliableAttachment) return ForwardBatchOutcome.AttachmentFailed
    if (successCount > 0) return ForwardBatchOutcome.Partial(successCount, failedCount)
    return ForwardBatchOutcome.Failed
}

/**
 * 转发附带留言：向指定目标会话发送一条普通文本消息。
 * 写入 v2 持久发件箱；失败保留 SENDING 由进程级运行时重试。
 */
fun ChatDetailViewModel.sendTextToChat(targetChatId: String, text: String) {
    val trimmed = text.trim()
    if (trimmed.isBlank()) return
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.MESSAGE_FORWARDING)) return
    val targetChat = _uiState.value.forwardTargets.firstOrNull { it.id == targetChatId } ?: return
    viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                conversationForwardCoordinator.sendNote(targetChat, trimmed)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w("ChatDetailViewModel", "forward note send failed", error)
        }
    }
}

/**
 * 批量转发：将消息与附带留言委托给 DefaultConversationForwardCoordinator 统一处理。
 * UI 仅接收逐目标结果并更新状态，不再循环调用底层发送或附件实现。
 */
fun ChatDetailViewModel.forwardMessagesBatch(messages: List<Message>, targetChatIds: List<String>, note: String?) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.MESSAGE_FORWARDING)) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.message_forwarding_disabled)) }
        return
    }
    val usable = messages.filter {
        it.type in DefaultConversationForwardCoordinator.FORWARDABLE_TYPES
    }
    if (usable.isEmpty() || targetChatIds.isEmpty()) return
    if (_uiState.value.isForwarding) return
    viewModelScope.launch {
        _uiState.update { it.copy(isForwarding = true, groupEncryptionWarning = null) }
        val batchKey = "forward_" + UUID.randomUUID()
        val requests = usable.mapIndexed { index, msg ->
            ForwardRequest(
                sourceConversationId = activeChatId,
                sourceMessageId = msg.id,
                targetConversationIds = targetChatIds,
                caption = if (index == usable.lastIndex) note?.takeIf { it.isNotBlank() } else null,
                idempotencyKey = "$batchKey:${msg.id}",
            )
        }
        val resultMap = try {
            withContext(Dispatchers.IO) {
                conversationForwardCoordinator.forwardBatch(requests)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            _uiState.update { it.copy(isForwarding = false) }
            throw error
        } catch (error: Throwable) {
            emptyMap()
        }
        val allResults = resultMap.values.flatten()
        val outcome = forwardBatchOutcome(
            allResults = allResults,
            hasReliableAttachment = usable.any { msg -> msg.type in RELIABLE_ATTACHMENT_TYPES },
        )
        val warning = when (outcome) {
            ForwardBatchOutcome.Forwarded -> text(R.string.chat_forwarded)
            ForwardBatchOutcome.SecretBlocked -> text(R.string.secret_chat_forward_blocked)
            ForwardBatchOutcome.AttachmentFailed -> text(R.string.chat_attachment_upload_failed)
            ForwardBatchOutcome.Failed -> text(R.string.chat_forward_failed)
            is ForwardBatchOutcome.Partial -> text(
                R.string.chat_forward_partial,
                outcome.successCount,
                outcome.failedCount,
            )
        }
        _uiState.update { it.copy(isForwarding = false, groupEncryptionWarning = warning) }
    }
}

internal fun ChatDetailViewModel.forwardPreview(type: MessageType, content: String): String =
    forwardPreviewText(type)?.let { text(chatMessagePreviewTextResId(it)) } ?: content.take(40)
