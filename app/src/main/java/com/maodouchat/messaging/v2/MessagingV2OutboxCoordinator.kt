package com.maodouchat.messaging.v2

import com.maodouchat.core.model.EncryptedDeviceEnvelopeRequestV2
import com.maodouchat.domain.messaging.MessagingV2StaleGroupControlException
import com.maodouchat.core.model.SendMessageRequestV2
import com.maodouchat.data.local.dao.MessagingV2Dao
import com.maodouchat.data.local.entity.MessagingV2OutboxEntity
import com.maodouchat.data.local.entity.MessagingV2OutboxState
import com.maodouchat.domain.messaging.OutboxClaimAction
import com.maodouchat.domain.messaging.OutboxFailurePolicy
import com.maodouchat.domain.messaging.OutboxFlushLimits
import com.maodouchat.domain.messaging.OutboxGiveUpPolicy
import com.maodouchat.domain.messaging.OutboxKind
import com.maodouchat.domain.messaging.OutboxRetryPolicy
import com.maodouchat.domain.messaging.OutboxTerminalPort
import com.maodouchat.domain.messaging.decideOutboxClaimAction
import com.maodouchat.domain.messaging.outboxAttachmentIds
import com.maodouchat.domain.messaging.outboxTopicId
import com.maodouchat.network.ApiService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Persistent send state machine. Screens enqueue local commands and never perform transport. */
class MessagingV2OutboxCoordinator(
    private val dao: MessagingV2Dao,
    private val preparer: MessagingV2EnvelopePreparer,
    private val onCompleted: suspend (MessagingV2OutboxEntity) -> Unit = {},
    private val onTopicAssigned: suspend (message: MessagingV2OutboxEntity, topicId: String, serverTimestamp: Long) -> Unit = { _, _, _ -> },
    private val onTerminalFailure: suspend (message: MessagingV2OutboxEntity, statusCode: Int?, serverCode: String?) -> Unit = { _, _, _ -> },
    /**
     * 放弃终态的落库端口（删 outbox 行 + 消息置 FAILED，单事务）。只有真的走到放弃路径才需要，
     * 生产装配必须提供；纯逻辑单测可以不给。
     */
    private val terminalPort: OutboxTerminalPort? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSendInvalidation: (ownerUserId: String, conversationId: String, refreshPreKeys: Boolean) -> Unit = { _, _, _ -> },
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    suspend fun flush(token: String, ownerUserId: String) {
        mutex.withLock {
            require(token.isNotBlank() && ownerUserId.isNotBlank())
            val now = clock()
            dao.recoverStaleOutboxClaims(
                ownerUserId = ownerUserId,
                staleBefore = now - OutboxFlushLimits.STALE_CLAIM_MS,
                now = now,
            )
            repeat(OutboxFlushLimits.MAX_MESSAGES_PER_RUN) {
                val claimed = dao.claimNextOutbox(ownerUserId, clock()) ?: return
                when (val action = decideOutboxClaimAction(claimed.state)) {
                    OutboxClaimAction.Prepare -> if (prepare(token, claimed)) return
                    OutboxClaimAction.Send -> if (send(token, claimed)) return
                    is OutboxClaimAction.Invalid ->
                        error("messaging_v2_invalid_claim_state:${action.state}")
                }
            }
        }
    }

    private suspend fun prepare(token: String, message: MessagingV2OutboxEntity): Boolean {
        try {
            val prepared = preparer.prepare(token, message)
            val encoded = json.encodeToString(
                ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                prepared.envelopes,
            )
            check(
                dao.storePreparedOutbox(
                    messageId = message.messageId,
                    ownerUserId = message.ownerUserId,
                    envelopesJson = encoded,
                    groupRevision = prepared.groupRevision,
                    now = clock(),
                ) == 1,
            ) { "messaging_v2_outbox_prepare_state_lost" }
            return false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (error is MessagingV2StaleGroupControlException) {
                check(
                    dao.discardOutbox(
                        message.messageId,
                        message.ownerUserId,
                        MessagingV2OutboxState.PREPARING,
                    ) == 1,
                ) { "messaging_v2_stale_control_discard_lost" }
                return false
            }
            return markFailure(
                message = message,
                expectedState = MessagingV2OutboxState.PREPARING,
                failedWhilePreparing = true,
                error = error,
            )
        }
    }

    private suspend fun send(token: String, message: MessagingV2OutboxEntity): Boolean {
        try {
            val encoded = requireNotNull(message.preparedEnvelopesJson) {
                "messaging_v2_prepared_envelopes_missing"
            }
            val envelopes = json.decodeFromString(
                ListSerializer(EncryptedDeviceEnvelopeRequestV2.serializer()),
                encoded,
            )
            val topicId = if (message.kind == OutboxKind.DATA) outboxTopicId(message.localPayload) else null
            val response = ApiService.sendMessageV2(
                token,
                SendMessageRequestV2(
                    id = message.messageId,
                    conversationId = message.conversationId,
                    kind = message.kind,
                    clientTimestamp = message.clientTimestamp,
                    groupRevision = message.groupRevision,
                    attachmentIds = outboxAttachmentIds(message.localPayload),
                    topicId = topicId,
                    envelopes = envelopes,
                ),
            ).getOrThrow()
            val confirmedTopicId = response.topicId?.trim()?.takeIf { it.isNotEmpty() }
            if (confirmedTopicId != null) {
                try {
                    onTopicAssigned(message, confirmedTopicId, response.serverTimestamp)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
            }
            onCompleted(message)
            check(dao.completeOutbox(message.messageId, message.ownerUserId) == 1) {
                "messaging_v2_outbox_send_state_lost"
            }
            return false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            when (OutboxFailurePolicy.serverCode(error)) {
                "DEVICE_COVERAGE_MISMATCH" ->
                    onSendInvalidation(message.ownerUserId, message.conversationId, true)
                "GROUP_REVISION_MISMATCH",
                "CONVERSATION_NOT_FOUND",
                "NOT_PARTICIPANT",
                "CONVERSATION_BLOCKED",
                -> onSendInvalidation(message.ownerUserId, message.conversationId, false)
            }
            if (OutboxFailurePolicy.shouldDiscardStaleGroupControl(error, message.kind)) {
                check(
                    dao.discardOutbox(
                        message.messageId,
                        message.ownerUserId,
                        MessagingV2OutboxState.SENDING,
                    ) == 1,
                ) { "messaging_v2_stale_control_send_discard_lost" }
                return false
            }
            return markFailure(
                message = message,
                expectedState = MessagingV2OutboxState.SENDING,
                failedWhilePreparing = false,
                error = error,
            )
        }
    }

    private suspend fun markFailure(
        message: MessagingV2OutboxEntity,
        expectedState: String,
        failedWhilePreparing: Boolean,
        error: Exception,
    ): Boolean {
        val now = clock()
        val attemptsAfterFailure = message.attempts + 1
        val classification = OutboxFailureClassification.classify(error)
        val authenticationFailure = OutboxFailurePolicy.isAuthenticationFailure(error)
        if (
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = attemptsAfterFailure,
                createdAt = message.createdAt,
                now = now,
                errorCode = OutboxFailurePolicy.serverCode(error),
                transientFailure = classification == OutboxFailureClassification.Kind.TRANSIENT,
                permanentFailure = classification == OutboxFailureClassification.Kind.PERMANENT,
            )
        ) {
            // 放弃终态：不再安排下一次重试，而是删掉 outbox 行并把消息标记 FAILED，
            // 否则它会永远占着槽位、每 5 分钟打一次必然失败的请求，界面上一直转圈。
            val failed = requireNotNull(terminalPort) { "messaging_v2_outbox_terminal_port_missing" }
                .failTerminal(
                    messageId = message.messageId,
                    ownerUserId = message.ownerUserId,
                    expectedState = expectedState,
                )
            if (failed) {
                try {
                    onTerminalFailure(
                        message,
                        OutboxFailurePolicy.statusCode(error),
                        OutboxFailurePolicy.serverCode(error),
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
            }
            return authenticationFailure
        }
        val decision = OutboxRetryPolicy.decide(
            error = error,
            failedWhilePreparing = failedWhilePreparing,
            attempts = attemptsAfterFailure,
            now = now,
        )
        dao.markOutboxFailed(
            messageId = message.messageId,
            ownerUserId = message.ownerUserId,
            expectedState = expectedState,
            retryState = when (decision.target) {
                OutboxRetryPolicy.RetryTarget.RE_ENCRYPT -> MessagingV2OutboxState.RETRY_PREPARE
                OutboxRetryPolicy.RetryTarget.RESEND -> MessagingV2OutboxState.RETRY_SEND
            },
            errorCode = decision.errorCode,
            nextAttemptAt = decision.nextAttemptAt,
            now = now,
        )
        return authenticationFailure
    }

    // 刷写常量见 :domain:messaging 的 OutboxFlushLimits。
}
