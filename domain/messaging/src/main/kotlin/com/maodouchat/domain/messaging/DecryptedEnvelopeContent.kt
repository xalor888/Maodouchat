package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content

/**
 * Decides whether freshly decrypted plaintext carries committable content.
 * Returns the content, or null when the plaintext does not decode or the
 * content fails the content policy for its envelope kind — a sender-controlled
 * kind must never smuggle a mismatched payload into the timeline.
 */
fun decryptedEnvelopeContent(kind: String, plaintext: String): MessagingV2Content? {
    return decideDecryptedEnvelopeContent(kind, plaintext).committableContent()
}

/** Fail-safe inbound decision for freshly decrypted plaintext. */
fun decideDecryptedEnvelopeContent(
    kind: String,
    plaintext: String,
): MessagingV2ContentDecision {
    val content = decodeMessagingV2ContentFailSafe(plaintext)
        ?: return MessagingV2ContentDecision.Reject("undecodable_content")
    return MessagingV2ContentPolicy.decide(kind, content)
}
