package com.maodouchat.domain.messaging

import kotlinx.serialization.json.Json

/**
 * Forward-compatible decoder for the real V2 wire model.
 *
 * `MessagingV2Content` is what the app encrypts, journals and decrypts; the typed
 * [ContentEnvelope] model is not on this transport. Keeping one shared decoder here means the
 * three inbound entry points (fresh decrypt, duplicate recovery, SERVICE plaintext) cannot drift
 * back to strict unknown-key handling.
 */
internal val messagingV2ContentJson = Json { ignoreUnknownKeys = true }

/** Decodes a V2 payload, tolerating unknown fields. Malformed known fields still fail closed. */
fun decodeMessagingV2ContentFailSafe(plaintext: String): MessagingV2Content? =
    runCatching { messagingV2ContentJson.decodeFromString<MessagingV2Content>(plaintext) }.getOrNull()
