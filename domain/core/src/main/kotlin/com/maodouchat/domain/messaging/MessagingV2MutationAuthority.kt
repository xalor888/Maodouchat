package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessagingV2EventAction

/** Receiver-side authorization for mutations carried by the blind v2 relay. */
object MessagingV2MutationAuthority {
    fun canApply(
        action: String,
        targetSenderUserId: String,
        envelopeSenderUserId: String,
        envelopeSenderDeviceId: Int,
        envelopeKind: String,
    ): Boolean {
        if (
            action !in setOf(
                MessagingV2EventAction.EDIT,
                MessagingV2EventAction.REVOKE,
                MessagingV2EventAction.DELETE,
            )
        ) return true

        if (targetSenderUserId == envelopeSenderUserId) return true
        return action == MessagingV2EventAction.DELETE &&
            envelopeKind == EnvelopeKind.SERVICE &&
            envelopeSenderDeviceId == 0 &&
            envelopeSenderUserId == "system"
    }
}
