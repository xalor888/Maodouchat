package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MarkdownDetectionPolicy
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Owns forwarding order and the durable commit boundary.
 *
 * Text-like messages are complete once the injected [commandFacade] or compatibility
 * [stageMessage] returns. UI projection, list preview, sounds, and other post-commit work may
 * fail but cannot turn the durable message into FAILED or cause a retry of the same forward.
 */
class DefaultConversationForwardCoordinator(
    private val ownerUserId: () -> String,
    private val token: () -> String,
    private val sessionActive: (ownerUserId: String) -> Boolean,
    private val fetchTargets: suspend (token: String) -> Result<List<Chat>>,
    private val resolveTargets: suspend (token: String, targets: List<Chat>) -> List<Chat> = { _, targets -> targets },
    private val stageMessage: suspend (message: Message, groupRevision: Long?) -> Unit = { _, _ -> },
    private val commandFacade: DefaultConversationCommandFacade? = null,
    private val forwardAttachment: (suspend (
        target: Chat,
        message: Message,
        messageId: String,
        sourceName: String?,
        ownerUserId: String,
    ) -> Unit)? = null,
    private val attachmentIntentController: AttachmentIntentController? = null,
    private val getMessageById: (suspend (messageId: String) -> Message?)? = null,
    private val getChatById: (suspend (chatId: String) -> Chat?)? = null,
    private val isChatLocked: (suspend (chatId: String) -> Boolean)? = null,
    private val onDurableMessage: (Message) -> Unit = {},
    private val onMessageSent: (chatId: String, preview: String, type: MessageType) -> Unit = { _, _, _ -> },
    private val preview: (type: MessageType, plainContent: String) -> String = { _, content -> content.take(40) },
    private val messageId: () -> String = { "m_${UUID.randomUUID()}" },
    private val now: () -> Long = System::currentTimeMillis,
) : ConversationForwardCoordinator {
    suspend fun loadTargets(activeChatId: String): List<Chat> {
        val owner = requireSession()
        val liveToken = token().trim()
        val targets = fetchTargets(liveToken).getOrThrow()
        ensureSession(owner)
        return targets
            .filter { it.id != activeChatId && !it.archived }
            .sortedWith(
                compareByDescending<Chat> { it.pinnedAt > 0L }
                    .thenByDescending { it.pinnedAt }
                    .thenByDescending { it.lastMessageTime },
            )
    }

    suspend fun sendNote(target: Chat, text: String): Message {
        val owner = requireSession()
        val resolvedTarget = resolveCurrentTargets(owner, listOf(target)).single()
        return sendNoteResolved(owner, resolvedTarget, text)
    }

    private suspend fun sendNoteResolved(owner: String, target: Chat, text: String): Message {
        ensureSession(owner)
        val normalized = text.trim()
        require(normalized.isNotBlank()) { "forward_note_empty" }
        commandFacade?.let { facade ->
            return when (val staged = facade.sendText(target, owner, normalized)) {
                is ConversationCommandOutcome.Staged -> {
                    stageAndPublish(target, staged.message, normalized.take(40), alreadyStaged = true)
                    staged.message
                }
                is ConversationCommandOutcome.Rejected -> error("forward_note_rejected:${staged.reason}")
            }
        }
        val markdown = MarkdownDetectionPolicy.looksLikeMarkdown(normalized)
        val type = if (markdown) MessageType.MARKDOWN else MessageType.TEXT
        val message = Message(
            id = messageId(),
            chatId = target.id,
            senderId = owner,
            content = normalized,
            type = type,
            timestamp = now(),
            status = MessageStatus.SENDING,
            meta = MessageMeta(markdown = markdown),
        )
        stageAndPublish(target, message, normalized.take(40))
        return message
    }

    suspend fun forward(
        target: Chat,
        message: Message,
        sourceName: String?,
    ): Message? {
        val owner = requireSession()
        val resolvedTarget = resolveCurrentTargets(owner, listOf(target)).single()
        return forwardResolved(owner, resolvedTarget, message, sourceName)
    }

    private suspend fun forwardResolved(
        owner: String,
        target: Chat,
        message: Message,
        sourceName: String?,
    ): Message? {
        ensureSession(owner)
        ensureForwardable(message.type)
        val id = messageId()
        if (message.type in ATTACHMENT_TYPES) {
            forwardAttachmentResolved(target, message, id, sourceName, owner)
            return null
        }

        val facade = commandFacade
        if (facade != null) {
            val staged = facade.forwardText(
                target = target,
                ownerUserId = owner,
                source = message,
                sourceName = sourceName,
            )
            return when (staged) {
                is ConversationCommandOutcome.Staged -> {
                    stageAndPublish(target, staged.message, preview(message.type, message.parsedContent()), alreadyStaged = true)
                    staged.message
                }
                is ConversationCommandOutcome.Rejected -> throw IllegalStateException("forward_rejected:${staged.reason}")
            }
        }
        val plainContent = message.parsedContent()
        val existingMeta = message.parsedMeta()
        val forwardMeta = existingMeta.copy(
            forwardedFrom = existingMeta.forwardedFrom ?: sourceName,
        )
        val local = Message(
            id = id,
            chatId = target.id,
            senderId = owner,
            content = MessageJsonPolicy.composeContentWithMeta(plainContent, forwardMeta),
            type = message.type,
            timestamp = now(),
            status = MessageStatus.SENDING,
            meta = forwardMeta,
        )
        stageAndPublish(target, local, preview(message.type, plainContent))
        return local
    }

    private suspend fun forwardAttachmentResolved(
        target: Chat,
        message: Message,
        id: String,
        sourceName: String?,
        owner: String,
    ) {
        if (forwardAttachment != null) {
            forwardAttachment.invoke(target, message, id, sourceName, owner)
            return
        }
        val controller = attachmentIntentController
            ?: throw IllegalStateException("no_attachment_forwarder_provided")
        val existingMeta = message.parsedMeta()
        val kind = when (message.type) {
            MessageType.IMAGE -> AttachmentKind.IMAGE
            MessageType.GIF -> AttachmentKind.GIF
            MessageType.VIDEO -> AttachmentKind.VIDEO
            MessageType.VOICE -> AttachmentKind.VOICE
            MessageType.FILE -> AttachmentKind.FILE
            MessageType.STICKER -> AttachmentKind.STICKER
            MessageType.LOCATION -> AttachmentKind.LOCATION
            else -> AttachmentKind.FILE
        }
        // 转发必须把「阅后即焚 / 剧透」一起带走：这两个标记只存在于源消息的 MessageMeta 里，
        // 不带过去的话，阅后即焚的图片会在目标会话里退化成普通图片——阅后即焚的保护被绕过。
        // 可见性归一沿用既有策略（AttachmentIntentPolicy），不另造一套规则：
        // 类型不支持阅后即焚就降级为普通媒体，开启阅后即焚时剧透遮罩让位。
        val visibility = AttachmentIntentPolicy.resolveAttachmentVisibility(
            type = AttachmentIntentPolicy.messageTypeForKind(kind),
            viewOnce = existingMeta.viewOnce,
            spoilerMedia = existingMeta.spoilerMedia,
        )
        val intent = AttachmentIntent(
            conversationId = target.id,
            kind = kind,
            uri = message.parsedContent(),
            idempotencyKey = id,
            fileName = existingMeta.fileName,
            mimeType = existingMeta.fileMimeType,
            durationMs = existingMeta.voiceDurationMs,
            viewOnce = visibility.viewOnce,
            spoilerMedia = visibility.spoilerMedia,
            // 「已打开」是接收端本地状态，绝不继承：原会话打开过 ≠ 目标会话打开过。
            // 转发出去的副本必须是「未打开」，否则接收方永远看不到图。
            viewOnceOpened = false,
            extraData = existingMeta.forwardedFrom ?: sourceName,
        )
        val result = controller.submit(intent)
        if (result.isFailure) {
            throw result.exceptionOrNull() ?: IllegalStateException("attachment_forward_failed")
        }
    }

    override suspend fun forward(request: ForwardRequest): List<ForwardTargetResult> {
        val owner = try {
            requireSession()
        } catch (e: Throwable) {
            return request.targetConversationIds.map {
                ForwardTargetResult(it, success = false, reason = ForwardFailureReason.NOT_READY)
            }
        }

        val sourceChat = getChatById?.invoke(request.sourceConversationId)
        val isSecret = sourceChat?.isSecret == true
        val isLocked = isChatLocked?.invoke(request.sourceConversationId) == true

        val sourceMessage = getMessageById?.invoke(request.sourceMessageId)
        if (sourceMessage == null) {
            return request.targetConversationIds.map {
                ForwardTargetResult(it, success = false, reason = ForwardFailureReason.PERMANENT)
            }
        }

        val isTerminal = sourceMessage.status == MessageStatus.FAILED
        val policyResult = ForwardPolicy.evaluate(
            isSecretChat = isSecret,
            isTerminalMessage = isTerminal,
            senderForbidsForward = false,
            isPinLocked = isLocked,
        )

        if (policyResult != Forwardability.ALLOWED) {
            val failureReason = when (policyResult) {
                Forwardability.PIN_LOCKED_BLOCKED -> ForwardFailureReason.PIN_LOCKED
                Forwardability.SECRET_CHAT_BLOCKED, Forwardability.PRIVACY_BLOCKED -> ForwardFailureReason.FORBIDDEN
                Forwardability.TERMINAL_BLOCKED -> ForwardFailureReason.PERMANENT
                Forwardability.ALLOWED -> null
            }
            return request.targetConversationIds.map {
                ForwardTargetResult(it, success = false, reason = failureReason)
            }
        }

        if (sourceMessage.type !in FORWARDABLE_TYPES) {
            return request.targetConversationIds.map {
                ForwardTargetResult(it, success = false, reason = ForwardFailureReason.FORBIDDEN)
            }
        }

        val liveTargets = try {
            val targets = request.targetConversationIds.map { Chat(id = it) }
            resolveCurrentTargets(owner, targets)
        } catch (e: Throwable) {
            return request.targetConversationIds.map {
                ForwardTargetResult(it, success = false, reason = ForwardFailureReason.NOT_READY)
            }
        }
        val targetMap = liveTargets.associateBy(Chat::id)
        val sourceName = sourceChat?.participants?.firstOrNull { it.id == sourceMessage.senderId }?.name
        val results = mutableListOf<ForwardTargetResult>()

        for (targetId in request.targetConversationIds) {
            val target = targetMap[targetId]
            if (target == null) {
                results += ForwardTargetResult(targetId, success = false, reason = ForwardFailureReason.NOT_READY)
                continue
            }
            try {
                forwardResolved(owner, target, sourceMessage, sourceName)
                val caption = request.caption
                if (!caption.isNullOrBlank()) {
                    sendNoteResolved(owner, target, caption.trim())
                }
                results += ForwardTargetResult(targetId, success = true)
            } catch (e: CancellationException) {
                results += ForwardTargetResult(targetId, success = false, reason = ForwardFailureReason.CANCELLED)
                throw e
            } catch (e: Throwable) {
                results += ForwardTargetResult(targetId, success = false, reason = ForwardFailureReason.PERMANENT)
            }
        }

        return results
    }

    override suspend fun forwardBatch(requests: List<ForwardRequest>): Map<String, List<ForwardTargetResult>> =
        requests.associate { it.sourceMessageId to forward(it) }

    suspend fun forwardBatch(
        targets: List<Chat>,
        messages: List<Message>,
        note: String?,
        sourceName: (Message) -> String?,
    ): ForwardBatchResult {
        val owner = requireSession()
        val usable = messages.filter { it.type in FORWARDABLE_TYPES }
        var forwardedCount = 0
        var failedCount = 0
        var firstError: Throwable? = null
        var attachmentFailed = false
        val normalizedNote = note?.trim()?.takeIf(String::isNotBlank)
        val resolvedTargets = resolveCurrentTargets(owner, targets.distinctBy(Chat::id))

        for (target in resolvedTargets) {
            ensureSession(owner)
            var targetHadError = false
            for (message in usable) {
                try {
                    forwardResolved(owner, target, message, sourceName(message))
                    forwardedCount += 1
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    targetHadError = true
                    failedCount += 1
                    if (firstError == null) firstError = error
                    if (message.type in ATTACHMENT_TYPES) attachmentFailed = true
                }
            }
            if (normalizedNote != null && !targetHadError) {
                try {
                    sendNoteResolved(owner, target, normalizedNote)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    // The forwarded messages are already durable. A note failure is independent.
                    if (firstError == null) firstError = error
                }
            }
        }
        return ForwardBatchResult(
            forwardedCount = forwardedCount,
            failedCount = failedCount,
            firstError = firstError,
            attachmentFailed = attachmentFailed,
        )
    }

    private suspend fun stageAndPublish(
        target: Chat,
        message: Message,
        preview: String,
        alreadyStaged: Boolean = false,
    ) {
        val owner = message.senderId
        ensureSession(owner)
        if (!alreadyStaged) {
            stageMessage(
                message,
                target.memberRevision.takeIf { target.isGroup && it > 0L },
            )
        }
        onDurableMessage(message)
        runCatching { onMessageSent(target.id, preview, message.type) }
    }

    private suspend fun resolveCurrentTargets(owner: String, targets: List<Chat>): List<Chat> {
        ensureSession(owner)
        val resolved = resolveTargets(token().trim(), targets)
        ensureSession(owner)
        val requestedIds = targets.map(Chat::id).toSet()
        val resolvedById = resolved.associateBy(Chat::id)
        return targets.map { requested ->
            val live = resolvedById[requested.id]
                ?: throw IllegalStateException("forward_target_missing:${requested.id}")
            if (live.isGroup && live.memberRevision <= 0L) {
                throw IllegalStateException("group_epoch_unknown:${live.id}")
            }
            live
        }.also {
            check(it.map(Chat::id).toSet() == requestedIds) { "forward_target_resolution_mismatch" }
        }
    }

    private fun requireSession(): String {
        val owner = ownerUserId().trim()
        if (owner.isBlank() || token().isBlank() || !sessionActive(owner)) {
            throw ConversationForwardSessionException("forward_session_missing")
        }
        return owner
    }

    private fun ensureSession(owner: String) {
        if (!sessionActive(owner)) {
            throw CancellationException("forward_session_changed")
        }
    }

    private fun ensureForwardable(type: MessageType) {
        if (type !in FORWARDABLE_TYPES) throw ConversationForwardUnsupportedException(type)
    }

    companion object {
        val ATTACHMENT_TYPES = setOf(
            MessageType.IMAGE,
            MessageType.GIF,
            MessageType.VIDEO,
            MessageType.VOICE,
            MessageType.FILE,
        )
        val FORWARDABLE_TYPES = ATTACHMENT_TYPES + setOf(
            MessageType.TEXT,
            MessageType.MARKDOWN,
            MessageType.STICKER,
            MessageType.LOCATION,
        )
    }
}
