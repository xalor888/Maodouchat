package com.maodouchat.messaging.v2

import com.maodouchat.core.crypto.DecryptResult
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.data.local.dao.MessagingV2Dao
import com.maodouchat.data.local.entity.MessagingV2InboxEntity
import com.maodouchat.domain.messaging.DecryptPath
import com.maodouchat.domain.messaging.DuplicateEnvelopeRecovery
import com.maodouchat.domain.messaging.EnvelopeKind
import com.maodouchat.domain.messaging.MessagingV2ContentDecision
import com.maodouchat.domain.messaging.SENDER_KEY_INSTALL_FAILURE_MESSAGE
import com.maodouchat.domain.messaging.decideDecryptPath
import com.maodouchat.domain.messaging.decideDecryptedEnvelopeContent
import com.maodouchat.domain.messaging.decideDuplicateRecovery
import com.maodouchat.domain.messaging.decideServiceEnvelopeContent
import com.maodouchat.domain.messaging.decryptFailureMessage
import com.maodouchat.domain.messaging.isSenderKeyInstallFailure
import com.maodouchat.domain.messaging.resolveSenderKeyMissingEpoch

class SignalMessagingV2EnvelopeProcessor(
    private val signalProtocol: SignalProtocol,
    private val domainSink: MessagingV2DomainSink,
    private val groupRevisionProvider: suspend (String) -> Long?,
    private val onSenderKeyMissing: suspend (MessagingV2InboxEntity, Long) -> Unit = { _, _ -> },
    private val inboxDao: MessagingV2Dao? = null,
    private val onContentRejected: suspend (MessagingV2InboxEntity, String) -> Unit = { _, _ -> },
    private val onContentDegraded: suspend (MessagingV2InboxEntity, String) -> Unit = { _, _ -> },
    private val onFutureGroupEpoch: suspend (MessagingV2InboxEntity, Long?) -> Long? = { _, _ -> null },
) : MessagingV2EnvelopeProcessor {
    private data class DecryptAttempt(
        val result: DecryptResult,
        val currentEpoch: Long?,
    )

    override suspend fun process(envelope: MessagingV2InboxEntity) {
        if (envelope.kind == EnvelopeKind.SERVICE) {
            processServiceEnvelope(envelope)
            return
        }
        val attempt = decryptEnvelope(envelope)
        when (val decrypted = attempt.result) {
            is DecryptResult.Success -> handleDecryptedSuccess(envelope, decrypted.plaintext)
            DecryptResult.Duplicate -> handleDuplicate(envelope)
            DecryptResult.NoSession -> {
                resolveSenderKeyMissingEpoch(
                    ciphertextType = envelope.ciphertextType,
                    envelopeGroupRevision = envelope.groupRevision,
                    providedRevision = { attempt.currentEpoch ?: groupRevisionProvider(envelope.conversationId) },
                )?.let { onSenderKeyMissing(envelope, it) }
                error(decryptFailureMessage(decrypted))
            }
            DecryptResult.UntrustedIdentity,
            DecryptResult.FutureEpoch,
            DecryptResult.NotForThisDevice,
            DecryptResult.UnsupportedEnvelope,
            DecryptResult.Failed,
            -> error(decryptFailureMessage(decrypted))
        }
    }

    private suspend fun processServiceEnvelope(envelope: MessagingV2InboxEntity) {
        val decision = decideServiceEnvelopeContent(
            senderUserId = envelope.senderUserId,
            senderDeviceId = envelope.senderDeviceId,
            ciphertextType = envelope.ciphertextType,
            kind = envelope.kind,
            ciphertext = envelope.ciphertext,
        )
        applyContentDecision(envelope, decision)
    }

    private suspend fun decryptEnvelope(envelope: MessagingV2InboxEntity): DecryptAttempt {
        val decryptPath = decideDecryptPath(envelope.ciphertextType)
        if (decryptPath == DecryptPath.DEVICE) {
            return DecryptAttempt(
                result = signalProtocol.decryptDeviceCiphertext(
                    senderId = envelope.senderUserId,
                    senderDeviceId = envelope.senderDeviceId,
                    ciphertextType = envelope.ciphertextType,
                    ciphertext = envelope.ciphertext,
                ),
                currentEpoch = null,
            )
        }
        val initialEpoch = groupRevisionProvider(envelope.conversationId)
        val initialResult = signalProtocol.decryptGroupContentEnvelope(
            senderId = envelope.senderUserId,
            content = envelope.ciphertext,
            expectedGroupId = envelope.conversationId,
            currentEpoch = initialEpoch,
        )
        if (initialResult != DecryptResult.FutureEpoch) {
            return DecryptAttempt(initialResult, initialEpoch)
        }
        return refreshAndRetryFutureEpoch(envelope, initialEpoch)
    }

    private suspend fun refreshAndRetryFutureEpoch(
        envelope: MessagingV2InboxEntity,
        initialEpoch: Long?,
    ): DecryptAttempt {
        var currentEpoch = initialEpoch
        var result: DecryptResult = DecryptResult.FutureEpoch
        val refreshedRevision = onFutureGroupEpoch(envelope, initialEpoch)
        if (refreshedRevision != null && refreshedRevision > (initialEpoch ?: 0L)) {
            currentEpoch = refreshedRevision
            signalProtocol.clearDecryptRetryStateForSender(envelope.senderUserId)
            result = signalProtocol.decryptGroupContentEnvelope(
                senderId = envelope.senderUserId,
                content = envelope.ciphertext,
                expectedGroupId = envelope.conversationId,
                currentEpoch = refreshedRevision,
            )
        }
        if (result == DecryptResult.FutureEpoch) {
            val authoritativeRevision = refreshedRevision?.takeIf { it > 0L }
            val envelopeRevision = envelope.groupRevision ?: 0L
            val canRequestSenderKey = authoritativeRevision == null || envelopeRevision <= authoritativeRevision
            if (canRequestSenderKey) {
                // Never fall back to the known-stale local currentEpoch when requesting a newer key.
                resolveSenderKeyMissingEpoch(
                    ciphertextType = envelope.ciphertextType,
                    envelopeGroupRevision = envelope.groupRevision,
                    providedRevision = { authoritativeRevision },
                )?.let { onSenderKeyMissing(envelope, it) }
            }
        }
        return DecryptAttempt(result, currentEpoch)
    }

    private suspend fun handleDecryptedSuccess(envelope: MessagingV2InboxEntity, plaintext: String) {
        if (envelope.kind == EnvelopeKind.SENDER_KEY) {
            val outcome = signalProtocol.processSenderKeyDistributionEnvelope(
                senderId = envelope.senderUserId,
                content = plaintext,
                expectedGroupId = envelope.conversationId,
                currentEpoch = groupRevisionProvider(envelope.conversationId),
            )
            if (isSenderKeyInstallFailure(outcome)) {
                error(SENDER_KEY_INSTALL_FAILURE_MESSAGE)
            }
            return
        }
        // Journal before parsing/commit: the ratchet step is already persisted at
        // this point, so the journal is the only recovery path when the process
        // dies before the projection commits.
        inboxDao?.writePlaintextJournal(
            envelopeId = envelope.envelopeId,
            plaintext = plaintext,
            now = System.currentTimeMillis(),
        )
        // The sender controls `kind`; binding it after authenticated decryption
        // prevents DATA disguised as RECEIPT and ACKs poison payloads so they cannot
        // permanently block the ordered inbox.
        applyContentDecision(envelope, decideDecryptedEnvelopeContent(envelope.kind, plaintext))
    }

    private suspend fun handleDuplicate(envelope: MessagingV2InboxEntity) {
        // Sender-key installation is idempotent: a replayed distribution after a crash
        // is already installed and must be acknowledged instead of dead-lettered.
        if (envelope.kind == EnvelopeKind.SENDER_KEY) return
        // The ratchet step survived a previous attempt. Recover the projection from the
        // journal written before the original commit; otherwise acknowledge only when
        // the message verifiably reached the timeline. Anything else is retried into
        // the dead-letter path instead of silently losing the body.
        val journaled = inboxDao?.plaintextJournal(envelope.envelopeId)
        when (val recovery = decideDuplicateRecovery(envelope.kind, journaled) {
            inboxDao?.isMessageProjected(envelope.ownerUserId, envelope.messageId) == true
        }) {
            DuplicateEnvelopeRecovery.Acknowledge -> Unit
            DuplicateEnvelopeRecovery.Uncommitted -> error("messaging_v2_duplicate_uncommitted")
            is DuplicateEnvelopeRecovery.Recover -> {
                domainSink.commit(envelope, recovery.content)
                clearPlaintextJournal(envelope.envelopeId)
            }
            // Intentional skips (policy-rejected) and unrecoverable payloads are
            // acknowledged with the journal cleared so they cannot replay forever.
            DuplicateEnvelopeRecovery.DiscardJournal -> clearPlaintextJournal(envelope.envelopeId)
            is DuplicateEnvelopeRecovery.Unsupported -> {
                onContentRejected(envelope, recovery.reason)
                clearPlaintextJournal(envelope.envelopeId)
            }
        }
    }

    private suspend fun applyContentDecision(
        envelope: MessagingV2InboxEntity,
        decision: MessagingV2ContentDecision,
    ) {
        when (decision) {
            is MessagingV2ContentDecision.Accept -> domainSink.commit(envelope, decision.content)
            is MessagingV2ContentDecision.Degrade -> {
                onContentDegraded(envelope, decision.reason)
                domainSink.commit(envelope, decision.content)
            }
            is MessagingV2ContentDecision.Reject -> onContentRejected(envelope, decision.reason)
        }
    }

    private suspend fun clearPlaintextJournal(envelopeId: String) {
        inboxDao?.writePlaintextJournal(envelopeId, "", System.currentTimeMillis())
    }
}
