package com.maodouchat.messaging.v2

import com.maodouchat.notification.MessageNotificationService
import androidx.room.withTransaction
import com.maodouchat.MaodouchatApp
import com.maodouchat.attachment.AttachmentTransferCoordinator
import com.maodouchat.core.model.MessageMutationKind
import com.maodouchat.core.model.MessagingV2Event
import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.domain.messaging.MessagingV2MutationAuthority
import com.maodouchat.domain.messaging.ReactionMutationPolicy
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.data.local.entity.MessageMutationTombstoneEntity
import com.maodouchat.data.local.entity.MessageMutationTombstoneKind
import com.maodouchat.domain.messaging.MessageEventMissingTargetPolicy
import com.maodouchat.domain.messaging.editedMessage
import com.maodouchat.domain.messaging.revokedMessage
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagingV2AuthoritativeMutation
import com.maodouchat.data.repository.LocalMessageStore

import com.maodouchat.util.MediaCache
import com.maodouchat.util.ScheduledMessageScheduler
import kotlinx.coroutines.CancellationException

/** M02：EVENT 投影——把加密域事件（编辑/撤回/删除/回应/回执）落到本地时间线，与 DATA 投影解耦。 */
internal class MessageEventProjector(
    private val app: MaodouchatApp,
    private val messageStore: LocalMessageStore,
    private val ownerUserId: () -> String,
    private val receiptProjector: MessageReceiptProjector,
    private val onAuthoritativeMutation: suspend (MessagingV2AuthoritativeMutation) -> Unit = {},
    private val emitPreview: (String) -> Unit = MaodouchatApp::emitChatListPreviewRefresh,
    private val beforeRevokeCommit: suspend () -> Unit = {},
) {
    suspend fun projectEvent(envelope: MessagingV2InboxEntity, event: MessagingV2Event) {
        val owner = ownerUserId()
        if (app.database.messagingV2Dao().isMessageTerminal(owner, event.targetMessageId)) {
            cleanupTerminalArtifacts(
                conversationId = envelope.conversationId,
                messageId = event.targetMessageId,
                ownerUserId = owner,
            )
            return
        }

        val existing = messageStore.getMessageById(event.targetMessageId)
        if (existing == null) {
            when (val decision = MessageEventMissingTargetPolicy.decide(event.action)) {
                is MessageEventMissingTargetPolicy.MissingTargetDecision.Tombstone -> {
                    app.database.withTransaction {
                        app.database.messagingV2Dao().upsertMessageTombstone(
                            MessageMutationTombstoneEntity(
                                ownerUserId = owner,
                                messageId = event.targetMessageId,
                                conversationId = envelope.conversationId,
                                kind = decision.kind.name,
                                terminalAt = envelope.serverTimestamp,
                            ),
                        )
                    }
                    cleanupTerminalArtifacts(
                        conversationId = envelope.conversationId,
                        messageId = event.targetMessageId,
                        ownerUserId = owner,
                    )
                    if (event.action == MessagingV2EventAction.DELETE) {
                        MaodouchatApp.emitChatListPreviewRefresh(envelope.conversationId)
                    }
                    onAuthoritativeMutation(
                        MessagingV2AuthoritativeMutation(
                            conversationId = envelope.conversationId,
                            messageId = event.targetMessageId,
                            kind = decision.kind,
                        ),
                    )
                    return
                }
                MessageEventMissingTargetPolicy.MissingTargetDecision.NoOp -> return
                MessageEventMissingTargetPolicy.MissingTargetDecision.Error ->
                    error("messaging_v2_event_target_missing:${event.targetMessageId}")
            }
        }

        if (
            !MessagingV2MutationAuthority.canApply(
                action = event.action,
                targetSenderUserId = existing.senderId,
                envelopeSenderUserId = envelope.senderUserId,
                envelopeSenderDeviceId = envelope.senderDeviceId,
                envelopeKind = envelope.kind,
            )
        ) return

        when (event.action) {
            MessagingV2EventAction.EDIT -> applyEdit(existing, event, envelope.serverTimestamp)?.let {
                onAuthoritativeMutation(
                    MessagingV2AuthoritativeMutation(
                        conversationId = existing.chatId,
                        messageId = existing.id,
                        kind = MessageMutationKind.EDIT,
                        message = it,
                    ),
                )
            }
            MessagingV2EventAction.REVOKE -> {
                val revoked = app.database.withTransaction {
                    persistTerminalTombstone(owner, existing, MessageMutationTombstoneKind.REVOKE, envelope.serverTimestamp)
                    applyRevoke(existing, event, envelope.serverTimestamp).also { applied ->
                        if (applied != null) beforeRevokeCommit()
                    }
                }
                if (revoked != null) {
                    emitPreview(existing.chatId)
                    cleanupTerminalArtifacts(existing.chatId, existing.id, owner)
                    onAuthoritativeMutation(
                        MessagingV2AuthoritativeMutation(
                            conversationId = existing.chatId,
                            messageId = existing.id,
                            kind = MessageMutationKind.REVOKE,
                            message = revoked,
                        ),
                    )
                }
            }
            MessagingV2EventAction.DELETE -> {
                app.database.withTransaction {
                    persistTerminalTombstone(
                        ownerUserId = owner,
                        message = existing,
                        kind = MessageMutationTombstoneKind.DELETE,
                        terminalAt = envelope.serverTimestamp,
                    )
                    messageStore.deleteMessage(existing.id)
                    app.database.messageSearchDao().deleteDocument(existing.id)
                }
                cleanupTerminalArtifacts(existing.chatId, existing.id, owner)
                MaodouchatApp.emitChatListPreviewRefresh(existing.chatId)
                onAuthoritativeMutation(
                    MessagingV2AuthoritativeMutation(
                        conversationId = existing.chatId,
                        messageId = existing.id,
                        kind = MessageMutationKind.DELETE,
                    ),
                )
            }
            MessagingV2EventAction.REACTION_SET -> applyReactionSet(existing, envelope, event)
            MessagingV2EventAction.REACTION_SNAPSHOT -> applyReactionSnapshot(existing, envelope, event)
            MessagingV2EventAction.DELIVERY_RECEIPT -> receiptProjector.applyDeliveryReceipt(owner, existing, envelope)
            MessagingV2EventAction.READ_RECEIPT -> receiptProjector.applyReadReceipt(owner, existing, envelope, event)
            MessagingV2EventAction.PLAY_RECEIPT -> receiptProjector.applyPlayReceipt(owner, existing, envelope, event)
        }
    }

    private suspend fun applyEdit(
        existing: Message,
        event: MessagingV2Event,
        serverTimestamp: Long,
    ): Message? {
        val applied = messageStore.applyEditedMessage(
            editedMessage(existing, event, serverTimestamp) ?: return null,
        ) ?: return null
        MaodouchatApp.emitChatListPreviewRefresh(existing.chatId)
        return applied
    }

    private suspend fun applyRevoke(
        existing: Message,
        event: MessagingV2Event,
        serverTimestamp: Long,
    ): Message? {
        val applied = app.database.withTransaction {
            val updated = messageStore.applyRevokedMessage(
                revokedMessage(existing, event, serverTimestamp),
            ) ?: return@withTransaction null
            app.database.messageSearchDao().deleteDocument(existing.id)
            updated
        } ?: return null
        return applied
    }

    private suspend fun persistTerminalTombstone(
        ownerUserId: String,
        message: Message,
        kind: String,
        terminalAt: Long,
    ) {
        app.database.messagingV2Dao().upsertMessageTombstone(
            MessageMutationTombstoneEntity(
                ownerUserId = ownerUserId,
                messageId = message.id,
                conversationId = message.chatId,
                kind = kind,
                terminalAt = terminalAt,
            ),
        )
    }

    private suspend fun cleanupTerminalArtifacts(
        conversationId: String,
        messageId: String,
        ownerUserId: String,
    ) {
        runTerminalCleanupSteps(
            listOf(
                { AttachmentTransferCoordinator.discardTerminal(app, messageId, ownerUserId) },
                { MediaCache.deleteCachedMediaForMessage(app, messageId) },
                { app.database.messageSearchDao().deleteDocument(messageId) },
                {
                    app.database.scheduledMessageDao().deleteById(messageId, ownerUserId)
                    ScheduledMessageScheduler.cancel(app, messageId)
                },
                {
                    if (app.notificationCenter.removeMessageReferences(messageId)) {
                        MessageNotificationService.cancelMessage(app, conversationId)
                    }
                },
            ),
        )
    }

    private suspend fun applyReactionSet(
        existing: Message,
        envelope: MessagingV2InboxEntity,
        event: MessagingV2Event,
    ) {
        if (
            messageStore.mutateMessageReactions(existing.id) { reactions ->
                ReactionMutationPolicy.apply(
                    existing = reactions,
                    actorUserId = envelope.senderUserId,
                    emoji = event.reactionEmoji,
                    reactedAt = envelope.serverTimestamp,
                )
            } != null
        ) {
            MaodouchatApp.emitChatListPreviewRefresh(existing.chatId)
        }
    }

    private suspend fun applyReactionSnapshot(
        existing: Message,
        envelope: MessagingV2InboxEntity,
        event: MessagingV2Event,
    ) {
        if (
            messageStore.mutateMessageReactions(existing.id) { reactions ->
                ReactionMutationPolicy.applyLegacySnapshot(
                    existing = reactions,
                    actorUserId = envelope.senderUserId,
                    snapshot = event.reactions,
                    fallbackReactedAt = envelope.serverTimestamp,
                )
            } != null
        ) {
            MaodouchatApp.emitChatListPreviewRefresh(existing.chatId)
        }
    }
}

/** 顺序执行终态清理步骤：取消必须立即传播，其余异常聚合到首个失败后继续清理。 */
internal suspend fun runTerminalCleanupSteps(steps: List<suspend () -> Unit>) {
    var firstFailure: Exception? = null
    for (step in steps) {
        try {
            step()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (firstFailure == null) firstFailure = error else firstFailure.addSuppressed(error)
        }
    }
    firstFailure?.let { throw it }
}
