package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.MessagingV2EventAction
import com.maodouchat.domain.messaging.MessagingV2Content

/** Inbound decision for a decoded content payload. */
sealed interface MessagingV2ContentDecision {
    /** Safe to commit without changes. */
    data class Accept(val content: MessagingV2Content) : MessagingV2ContentDecision

    /** Safe to display only after the policy rewrote it into a readable degraded form. */
    data class Degrade(val content: MessagingV2Content, val reason: String) : MessagingV2ContentDecision

    /** Nothing may be committed; the caller must record [reason] instead of dropping silently. */
    data class Reject(val reason: String) : MessagingV2ContentDecision
}

fun MessagingV2ContentDecision.committableContent(): MessagingV2Content? = when (this) {
    is MessagingV2ContentDecision.Accept -> content
    is MessagingV2ContentDecision.Degrade -> content
    is MessagingV2ContentDecision.Reject -> null
}

/** Binds untrusted transport metadata to the authenticated encrypted application payload. */
object MessagingV2ContentPolicy {
    /** Attribute stamped on a degraded payload so the downgrade is inspectable downstream. */
    const val ATTRIBUTE_DEGRADED_CONTENT = "maodou.degradedContent"

    /**
     * Forward-compatible inbound policy.
     *
     * DATA/SERVICE payloads that are only newer than this client understand are rewritten into a
     * safe, readable form (body kept when present, explicit `[unsupported_version:N]` placeholder
     * otherwise). EVENT/RECEIPT/KEY_REQUEST payloads carry mutations whose future semantics are
     * unknown, so they are rejected with a reason the caller records instead of silently dropping.
     */
    fun decide(kind: String, content: MessagingV2Content): MessagingV2ContentDecision =
        when (kind) {
            KIND_DATA -> decideData(content)
            KIND_EVENT -> decideEvent(content, DOMAIN_EVENT_ACTIONS, kind)
            KIND_RECEIPT -> decideEvent(content, RECEIPT_ACTIONS, kind)
            KIND_KEY_REQUEST -> decideKeyRequest(content)
            KIND_SERVICE -> decideService(content)
            else -> reject("unsupported_kind:${token(kind, 32)}")
        }

    /** Strict direct-acceptance check: true only when [decide] returns [MessagingV2ContentDecision.Accept]. */
    fun accepts(kind: String, content: MessagingV2Content): Boolean =
        decide(kind, content) is MessagingV2ContentDecision.Accept

    private fun decideData(content: MessagingV2Content): MessagingV2ContentDecision {
        if (content.event != null) return reject("data_carries_event")
        if (content.type in RESERVED_CONTROL_TYPES) {
            return reject("reserved_control_type:${token(content.type)}")
        }
        return decideDisplayable(content, MAX_SUPPORTED_DATA_VERSION)
    }

    private fun decideService(content: MessagingV2Content): MessagingV2ContentDecision {
        val event = content.event
        if (event == null) {
            if (content.type in RESERVED_CONTROL_TYPES) {
                return reject("reserved_control_type:${token(content.type)}")
            }
            return decideDisplayable(content, MAX_SUPPORTED_SERVICE_VERSION)
        }
        if (content.version > MAX_SUPPORTED_SERVICE_VERSION) {
            return reject("unsupported_version:${content.version}")
        }
        if (content.version < MIN_SUPPORTED_VERSION) return reject("invalid_version:${content.version}")
        if (content.type != TYPE_EVENT) {
            return reject("content_type_mismatch:$KIND_SERVICE:${token(content.type)}")
        }
        return if (acceptsServiceEvent(content)) {
            MessagingV2ContentDecision.Accept(content)
        } else {
            reject("invalid_event_payload")
        }
    }

    private fun decideDisplayable(
        content: MessagingV2Content,
        maxSupportedVersion: Int,
    ): MessagingV2ContentDecision {
        if (content.version > maxSupportedVersion) {
            return degrade(content, "unsupported_version:${content.version}")
        }
        if (content.version < MIN_SUPPORTED_VERSION) return reject("invalid_version:${content.version}")
        if (knownMessageTypeOrNull(content.type) == null) {
            return degrade(content, "unsupported_type:${token(content.type)}")
        }
        return MessagingV2ContentDecision.Accept(content)
    }

    private fun decideEvent(
        content: MessagingV2Content,
        allowedActions: Set<String>,
        kind: String,
    ): MessagingV2ContentDecision {
        if (content.version > MAX_SUPPORTED_CONTROL_VERSION) {
            return reject("unsupported_version:${content.version}")
        }
        if (content.version < MIN_SUPPORTED_VERSION) return reject("invalid_version:${content.version}")
        if (content.type != TYPE_EVENT) {
            return reject("content_type_mismatch:$kind:${token(content.type)}")
        }
        val action = content.event?.action ?: return reject("missing_event")
        if (action !in allowedActions) return reject("unsupported_event_action:${token(action)}")
        return MessagingV2ContentDecision.Accept(content)
    }

    private fun decideKeyRequest(content: MessagingV2Content): MessagingV2ContentDecision {
        if (content.version > MAX_SUPPORTED_CONTROL_VERSION) {
            return reject("unsupported_version:${content.version}")
        }
        if (content.version < MIN_SUPPORTED_VERSION) return reject("invalid_version:${content.version}")
        return if (acceptsSenderKeyRequest(content)) {
            MessagingV2ContentDecision.Accept(content)
        } else {
            reject("invalid_key_request")
        }
    }

    private fun degrade(content: MessagingV2Content, reason: String): MessagingV2ContentDecision {
        val readableType = knownMessageTypeOrNull(content.type) ?: MessageType.TEXT
        val readableBody = content.body.takeIf(String::isNotBlank) ?: "[$reason]"
        return MessagingV2ContentDecision.Degrade(
            content = content.copy(
                type = readableType.name,
                body = readableBody,
                event = null,
                attributes = content.attributes + (ATTRIBUTE_DEGRADED_CONTENT to reason),
            ),
            reason = reason,
        )
    }

    private fun acceptsSenderKeyRequest(content: MessagingV2Content): Boolean =
        content.type == TYPE_SENDER_KEY_REQUEST &&
            content.event == null &&
            content.body.isEmpty() &&
            content.attachmentIds.isEmpty() &&
            content.attributes[ATTRIBUTE_REQUESTED_SENDER]?.isNotBlank() == true &&
            content.attributes[ATTRIBUTE_REQUESTED_SENDER]!!.length <= 50 &&
            content.attributes[ATTRIBUTE_FAILED_MESSAGE_ID]?.isNotBlank() == true &&
            content.attributes[ATTRIBUTE_FAILED_MESSAGE_ID]!!.length <= 100

    private fun acceptsServiceEvent(content: MessagingV2Content): Boolean {
        val event = content.event ?: return false
        if (content.type != TYPE_EVENT || event.targetMessageId.isBlank()) return false
        return when (event.action) {
            MessagingV2EventAction.EDIT ->
                event.content != null && event.editedAt != null && event.reactionEmoji == null && event.reactions.isEmpty()
            MessagingV2EventAction.DELETE ->
                event.content == null && event.editedAt == null && event.reactionEmoji == null && event.reactions.isEmpty()
            MessagingV2EventAction.REACTION_SET -> {
                val emoji = event.reactionEmoji
                event.content == null && event.editedAt == null &&
                    !emoji.isNullOrBlank() && emoji.length <= 32 && event.reactions.isEmpty()
            }
            else -> false
        }
    }

    private fun knownMessageTypeOrNull(type: String): MessageType? =
        MessageType.entries.firstOrNull { it.name.equals(type, ignoreCase = true) }

    private fun reject(reason: String): MessagingV2ContentDecision.Reject =
        MessagingV2ContentDecision.Reject(reason)

    private fun token(value: String, maxLength: Int = 40): String =
        value.take(maxLength).replace('\n', ' ').replace('\r', ' ')

    private val DOMAIN_EVENT_ACTIONS = setOf(
        MessagingV2EventAction.EDIT,
        MessagingV2EventAction.REVOKE,
        MessagingV2EventAction.DELETE,
        MessagingV2EventAction.REACTION_SET,
        MessagingV2EventAction.REACTION_SNAPSHOT,
    )
    private val RECEIPT_ACTIONS = setOf(
        MessagingV2EventAction.DELIVERY_RECEIPT,
        MessagingV2EventAction.READ_RECEIPT,
        MessagingV2EventAction.PLAY_RECEIPT,
    )
    private const val KIND_DATA = "DATA"
    private const val KIND_EVENT = "EVENT"
    private const val KIND_RECEIPT = "RECEIPT"
    private const val KIND_KEY_REQUEST = "KEY_REQUEST"
    private const val KIND_SERVICE = "SERVICE"
    private const val TYPE_EVENT = "EVENT"
    private const val TYPE_SENDER_KEY_REQUEST = "SENDER_KEY_REQUEST"
    private const val ATTRIBUTE_REQUESTED_SENDER = "requestedSenderUserId"
    private const val ATTRIBUTE_FAILED_MESSAGE_ID = "failedMessageId"
    private const val MIN_SUPPORTED_VERSION = 1
    private const val MAX_SUPPORTED_DATA_VERSION = 2
    private const val MAX_SUPPORTED_SERVICE_VERSION = 1
    private const val MAX_SUPPORTED_CONTROL_VERSION = 1
    private val RESERVED_CONTROL_TYPES = setOf(TYPE_EVENT, TYPE_SENDER_KEY_REQUEST, "SK_DIST")
}
