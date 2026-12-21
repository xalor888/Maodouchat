package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException

class OutgoingMessageCoordinator(
    private val resolveConversation: suspend () -> OutgoingConversationContext,
    private val stageDurableMessage: suspend (
        message: Message,
        groupRevision: Long?,
        body: String,
        type: MessageType,
    ) -> Unit,
    private val retryDurableMessage: suspend (
        message: Message,
        groupRevision: Long?,
        body: String,
        type: MessageType,
    ) -> Unit = stageDurableMessage,
    private val persistFailedMessage: suspend (Message) -> Unit,
    private val isOwnerSessionCurrent: (String) -> Boolean,
    private val onConvergenceWarning: (String, Throwable) -> Unit = { _, _ -> },
) {
    suspend fun enqueue(
        command: OutgoingMessageCommand,
        onDurableCommit: () -> Unit = {},
        onDurableFailure: () -> Unit = {},
        afterDurableCommit: suspend (OutgoingConversationContext, Message) -> Unit = { _, _ -> },
    ): OutgoingMessageResult = execute(
        command = command,
        durableOperation = stageDurableMessage,
        onDurableCommit = onDurableCommit,
        onDurableFailure = onDurableFailure,
        afterDurableCommit = afterDurableCommit,
    )

    suspend fun retry(command: OutgoingMessageCommand): OutgoingMessageResult = execute(
        command = command,
        durableOperation = retryDurableMessage,
    )

    private suspend fun execute(
        command: OutgoingMessageCommand,
        durableOperation: suspend (Message, Long?, String, MessageType) -> Unit,
        onDurableCommit: () -> Unit = {},
        onDurableFailure: () -> Unit = {},
        afterDurableCommit: suspend (OutgoingConversationContext, Message) -> Unit = { _, _ -> },
    ): OutgoingMessageResult {
        var durable = command.optimisticMessage
        val conversation: OutgoingConversationContext
        try {
            conversation = resolveConversation()
            durable = command.optimisticMessage.copy(chatId = conversation.conversationId)
            durableOperation(durable, conversation.groupRevision, command.body, command.type)
        } catch (cancelled: CancellationException) {
            invokeDurableCallback(onDurableFailure)
            throw cancelled
        } catch (error: Throwable) {
            invokeDurableCallback(onDurableFailure)
            val failed = durable.copy(status = MessageStatus.FAILED)
            if (failed.chatId.isNotBlank()) {
                persistFailedBestEffort(failed)
            }
            return OutgoingMessageResult.Failed(failed, error, durableCommitCompleted = false)
        }

        // durableOperation 已成功：从这里开始只允许 convergence 级副作用，任何非取消异常都不得
        // 再把消息改成 FAILED（否则用户会重发一条已经进入 outbox 的消息）。
        runPostCommitCallback(onDurableCommit)
        if (!isOwnerSessionCurrent(command.ownerUserId)) {
            throw CancellationException("outgoing_message_session_changed")
        }
        runPostCommitEffect("afterDurableCommit") {
            afterDurableCommit(conversation, durable)
        }
        return OutgoingMessageResult.Staged(durable, conversation)
    }

    private fun invokeDurableCallback(callback: () -> Unit) {
        try {
            callback()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 失败回调是展示层副作用，不能覆盖真正的发送/取消结果。
        }
    }

    private fun runPostCommitCallback(callback: () -> Unit) {
        try {
            callback()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            reportConvergenceWarning("onDurableCommit", error)
        }
    }

    private suspend fun runPostCommitEffect(
        name: String,
        effect: suspend () -> Unit,
    ) {
        try {
            effect()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            reportConvergenceWarning(name, error)
        }
    }

    private suspend fun persistFailedBestEffort(message: Message) {
        try {
            persistFailedMessage(message)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 失败投影落库失败只影响恢复能力，不能改变本次结果；取消必须继续上抛。
        }
    }

    private fun reportConvergenceWarning(operation: String, error: Throwable) {
        try {
            onConvergenceWarning(
                "outgoing message $operation failed after durable commit",
                error,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 日志端口自身失败不能影响已经 durable 提交的发送结果。
        }
    }
}
