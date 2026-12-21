package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.mergeMessageVersions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import com.maodouchat.core.model.ChatDetailUiState

// 内联内容发送（贴纸 / 实时位置 / 截屏告警文本）：乐观上屏 + V2 出站编排。
// 从 ChatDetailViewModel 纯搬移；调用方（扩展函数、截屏告警控制器）走 VM 的同签名委托。
class ChatInlineSendController(
    private val scope: CoroutineScope,
    private val ownerUserId: () -> String,
    private val token: () -> String,
    private val activeChatId: () -> String,
    private val updateState: ((ChatDetailUiState) -> ChatDetailUiState) -> Unit,
    private val textProvider: (Int, Array<out Any>) -> String,
    private val mergeMessages: (List<Message>, List<Message>) -> List<Message>,
    private val completions: ConcurrentHashMap<String, CompletableDeferred<Boolean>>,
    private val outgoingFacade: ChatOutgoingFacade,
    private val onMessageSent: (chatId: String, preview: String, typeName: String) -> Unit,
    private val sessionExpiredRes: Int,
    private val sendFailureText: (SendFailureKind) -> String,
    private val logWarning: (String, Throwable?) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private fun text(id: Int, vararg args: Any): String = textProvider(id, args)

    fun sendInlineContent(content: String, type: MessageType, preview: String): String? {
        val sendOwnerUserId = ownerUserId()
        if (token().isBlank() || sendOwnerUserId.isBlank()) {
            updateState {
                it.copy(
                    isSending = it.pendingSendCount > 0 || it.preparingAttachmentMessageIds.isNotEmpty(),
                    groupEncryptionWarning = text(sessionExpiredRes),
                )
            }
            return null
        }
        val msgId = "m_${UUID.randomUUID()}"
        val optimistic = Message(
            id = msgId,
            chatId = activeChatId(),
            senderId = sendOwnerUserId,
            content = content,
            type = type,
            timestamp = System.currentTimeMillis(),
            status = MessageStatus.SENDING,
        )
        val completion = CompletableDeferred<Boolean>()
        completions[msgId] = completion
        updateState {
            it.copy(
                messages = mergeMessageVersions(it.messages, listOf(optimistic)),
                pendingSendCount = it.pendingSendCount + 1,
                isSending = true,
            )
        }
        scope.launch {
            enqueueInlineViaMessagingV2(
                optimistic = optimistic,
                content = content,
                type = type,
                preview = preview,
                completion = completion,
            )
        }
        return msgId
    }

    private suspend fun enqueueInlineViaMessagingV2(
        optimistic: Message,
        content: String,
        type: MessageType,
        preview: String,
        completion: CompletableDeferred<Boolean>,
    ) {
        try {
            val result = withContext(ioDispatcher) {
                outgoingFacade.enqueue(
                    OutgoingMessageCommand(
                        ownerUserId = optimistic.senderId,
                        optimisticMessage = optimistic,
                        body = content,
                        type = type,
                    ),
                )
            }
            when (result) {
                is OutgoingMessageResult.Staged -> {
                    updateState { state ->
                        finishInFlightSend(state) {
                            it.copy(
                                messages = it.messages.map { msg ->
                                    if (msg.id == result.message.id) result.message else msg
                                },
                            )
                        }
                    }
                    onMessageSent(result.message.chatId, preview, type.name)
                    completion.complete(true)
                }
                is OutgoingMessageResult.Failed -> {
                    val warning = sendFailureMessage(result.error)
                    updateState { state ->
                        finishInFlightSend(state) {
                            it.copy(
                                messages = it.messages.map { msg ->
                                    if (msg.id == result.message.id) result.message else msg
                                },
                                groupEncryptionWarning = warning,
                            )
                        }
                    }
                    logWarning(
                        "v2 inline enqueue failed: ${result.error.message}",
                        result.error,
                    )
                    completion.complete(false)
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            updateState { state -> finishInFlightSend(state) }
            completion.cancel(error)
            throw error
        } finally {
            completions.remove(optimistic.id, completion)
        }
    }

    private fun finishInFlightSend(
        state: ChatDetailUiState,
        transform: (ChatDetailUiState) -> ChatDetailUiState = { it },
    ): ChatDetailUiState {
        val nextPending = (state.pendingSendCount - 1).coerceAtLeast(0)
        return transform(state).copy(
            pendingSendCount = nextPending,
            isSending = nextPending > 0 || state.preparingAttachmentMessageIds.isNotEmpty(),
        )
    }

    /** 异常 → 用户可理解文案；原始 message 只进日志。 */
    private fun sendFailureMessage(error: Throwable): String =
        sendFailureText(SendFailurePresenter.classify(error))
}
