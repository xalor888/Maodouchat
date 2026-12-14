package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.MessagingV2Content

/**
 * A SERVICE-kind envelope is plaintext from the service sender, so it never
 * goes through Signal decryption. Returns the content to commit, or null
 * when the sender fails the service policy, the ciphertext does not decode,
 * or the content fails the content policy for its kind.
 */
fun serviceEnvelopeContent(
    senderUserId: String,
    senderDeviceId: Int,
    ciphertextType: String,
    kind: String,
    ciphertext: String,
): MessagingV2Content? {
    return decideServiceEnvelopeContent(
        senderUserId = senderUserId,
        senderDeviceId = senderDeviceId,
        ciphertextType = ciphertextType,
        kind = kind,
        ciphertext = ciphertext,
    ).committableContent()
}

/** Fail-safe inbound decision for a plaintext SERVICE envelope. */
fun decideServiceEnvelopeContent(
    senderUserId: String,
    senderDeviceId: Int,
    ciphertextType: String,
    kind: String,
    ciphertext: String,
): MessagingV2ContentDecision {
    if (!MessagingV2ServiceEnvelopePolicy.accepts(senderUserId, senderDeviceId, ciphertextType)) {
        return MessagingV2ContentDecision.Reject("service_sender_rejected")
    }
    val content = decodeMessagingV2ContentFailSafe(ciphertext)
        ?: return MessagingV2ContentDecision.Reject("undecodable_content")
    return MessagingV2ContentPolicy.decide(kind, content)
}
