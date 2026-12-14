package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content

/** Outcome of recovering a duplicate (replayed) envelope from the plaintext journal. */
sealed interface DuplicateEnvelopeRecovery {
    /** Nothing left to do: the message already reached the timeline. */
    data object Acknowledge : DuplicateEnvelopeRecovery

    /** No journal and no projection: the body is genuinely lost, fail loudly. */
    data object Uncommitted : DuplicateEnvelopeRecovery

    /** The journal holds committable content: commit it, then clear the journal. */
    data class Recover(val content: MessagingV2Content) : DuplicateEnvelopeRecovery

    /** The journal does not decode: clear it so it cannot replay forever. */
    data object DiscardJournal : DuplicateEnvelopeRecovery

    /** The journal decodes but policy rejects it; clear it and record [reason]. */
    data class Unsupported(val reason: String) : DuplicateEnvelopeRecovery
}

/**
 * Decides how a duplicate envelope recovers. A blank journal counts as no
 * journal. The projection check runs only when there is no usable journal,
 * so callers can pass a lazy lookup. The caller owns the side effects: commit
 * for [DuplicateEnvelopeRecovery.Recover], journal clearing for
 * [DuplicateEnvelopeRecovery.Recover], [DuplicateEnvelopeRecovery.DiscardJournal] and
 * [DuplicateEnvelopeRecovery.Unsupported], recording the reason for
 * [DuplicateEnvelopeRecovery.Unsupported], and failing for
 * [DuplicateEnvelopeRecovery.Uncommitted].
 */
suspend fun decideDuplicateRecovery(
    kind: String,
    journaledPlaintext: String?,
    isMessageProjected: suspend () -> Boolean,
): DuplicateEnvelopeRecovery {
    val journaled = journaledPlaintext?.takeIf(String::isNotBlank)
        ?: return if (isMessageProjected()) {
            DuplicateEnvelopeRecovery.Acknowledge
        } else {
            DuplicateEnvelopeRecovery.Uncommitted
        }
    val content = decodeMessagingV2ContentFailSafe(journaled)
    if (content == null) return DuplicateEnvelopeRecovery.DiscardJournal
    return when (val decision = MessagingV2ContentPolicy.decide(kind, content)) {
        is MessagingV2ContentDecision.Accept -> DuplicateEnvelopeRecovery.Recover(decision.content)
        is MessagingV2ContentDecision.Degrade -> DuplicateEnvelopeRecovery.Recover(decision.content)
        is MessagingV2ContentDecision.Reject -> DuplicateEnvelopeRecovery.Unsupported(decision.reason)
    }
}
