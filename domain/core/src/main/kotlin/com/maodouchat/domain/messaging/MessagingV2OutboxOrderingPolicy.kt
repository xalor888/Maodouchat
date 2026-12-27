package com.maodouchat.domain.messaging

/** Mirrors the causal kinds enforced by the Room outbox selection query. */
object MessagingV2OutboxOrderingPolicy {
    fun requiresConversationOrder(kind: String): Boolean = kind in CAUSAL_KINDS
    fun mayBypassConversationOrder(kind: String): Boolean = kind in BYPASS_KINDS

    private val CAUSAL_KINDS = setOf(OutboxKind.DATA, OutboxKind.EVENT)
    private val BYPASS_KINDS = setOf(OutboxKind.SENDER_KEY, OutboxKind.KEY_REQUEST, OutboxKind.RECEIPT)
}
