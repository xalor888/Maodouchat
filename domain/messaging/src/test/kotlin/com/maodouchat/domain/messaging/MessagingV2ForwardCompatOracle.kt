package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessagingV2EventAction

/**
 * Hand-written restatement of the P1-MSG-01 forward-compatible commit rules, shared by the
 * existing fuzz oracles. It deliberately does not call production policy code, so a drift
 * between the two still fails the fuzz comparisons.
 */
private val ORACLE_TYPES = setOf(
    "TEXT", "MARKDOWN", "IMAGE", "GIF", "STICKER", "LOCATION", "VOICE", "VIDEO",
    "FILE", "NUDGE", "SK_DIST", "SYSTEM", "REVOKED",
)
private val ORACLE_RESERVED = setOf("EVENT", "SENDER_KEY_REQUEST", "SK_DIST")
private val ORACLE_DOMAIN_ACTIONS = setOf(
    MessagingV2EventAction.EDIT,
    MessagingV2EventAction.REVOKE,
    MessagingV2EventAction.DELETE,
    MessagingV2EventAction.REACTION_SET,
    MessagingV2EventAction.REACTION_SNAPSHOT,
)
private val ORACLE_RECEIPT_ACTIONS = setOf(
    MessagingV2EventAction.DELIVERY_RECEIPT,
    MessagingV2EventAction.READ_RECEIPT,
    MessagingV2EventAction.PLAY_RECEIPT,
)

internal fun oracleKnownMessageType(type: String): Boolean =
    ORACLE_TYPES.any { it.equals(type, ignoreCase = true) }

/** Mirrors `decide(...).committableContent()`: null means the payload is explicitly rejected. */
internal fun oracleCommittableContent(kind: String, content: MessagingV2Content): MessagingV2Content? =
    when (kind) {
        "DATA" -> oracleData(content)
        "EVENT" -> oracleControl(content, ORACLE_DOMAIN_ACTIONS)
        "RECEIPT" -> oracleControl(content, ORACLE_RECEIPT_ACTIONS)
        "KEY_REQUEST" -> oracleKeyRequest(content)
        "SERVICE" -> oracleService(content)
        else -> null
    }

private fun oracleData(content: MessagingV2Content): MessagingV2Content? {
    if (content.event != null) return null
    if (content.type in ORACLE_RESERVED) return null
    return oracleDisplayable(content, maxVersion = 2)
}

private fun oracleService(content: MessagingV2Content): MessagingV2Content? {
    val event = content.event
    if (event == null) {
        if (content.type in ORACLE_RESERVED) return null
        return oracleDisplayable(content, maxVersion = 1)
    }
    if (content.version != 1) return null
    if (content.type != "EVENT" || event.targetMessageId.isBlank()) return null
    val valid = when (event.action) {
        MessagingV2EventAction.EDIT ->
            event.content != null && event.editedAt != null &&
                event.reactionEmoji == null && event.reactions.isEmpty()
        MessagingV2EventAction.DELETE ->
            event.content == null && event.editedAt == null &&
                event.reactionEmoji == null && event.reactions.isEmpty()
        MessagingV2EventAction.REACTION_SET -> {
            val emoji = event.reactionEmoji
            event.content == null && event.editedAt == null &&
                !emoji.isNullOrBlank() && emoji.length <= 32 && event.reactions.isEmpty()
        }
        else -> false
    }
    return if (valid) content else null
}

private fun oracleDisplayable(content: MessagingV2Content, maxVersion: Int): MessagingV2Content? {
    if (content.version > maxVersion) {
        return oracleDegrade(content, "unsupported_version:${content.version}")
    }
    if (content.version < 1) return null
    if (!oracleKnownMessageType(content.type)) {
        return oracleDegrade(content, "unsupported_type:${oracleToken(content.type)}")
    }
    return content
}

private fun oracleControl(content: MessagingV2Content, allowed: Set<String>): MessagingV2Content? {
    if (content.version != 1) return null
    if (content.type != "EVENT") return null
    val action = content.event?.action ?: return null
    return if (action in allowed) content else null
}

private fun oracleKeyRequest(content: MessagingV2Content): MessagingV2Content? {
    if (content.version != 1) return null
    if (content.type != "SENDER_KEY_REQUEST" || content.event != null) return null
    if (content.body.isNotEmpty() || content.attachmentIds.isNotEmpty()) return null
    val requested = content.attributes["requestedSenderUserId"]
    val failed = content.attributes["failedMessageId"]
    if (requested == null || requested.isBlank() || requested.length > 50) return null
    if (failed == null || failed.isBlank() || failed.length > 100) return null
    return content
}

private fun oracleDegrade(content: MessagingV2Content, reason: String): MessagingV2Content {
    val readableType = ORACLE_TYPES.firstOrNull { it.equals(content.type, ignoreCase = true) } ?: "TEXT"
    val readableBody = content.body.takeIf(String::isNotBlank) ?: "[$reason]"
    return content.copy(
        type = readableType,
        body = readableBody,
        event = null,
        attributes = content.attributes + ("maodou.degradedContent" to reason),
    )
}

private fun oracleToken(value: String): String =
    value.take(40).replace('\n', ' ').replace('\r', ' ')
