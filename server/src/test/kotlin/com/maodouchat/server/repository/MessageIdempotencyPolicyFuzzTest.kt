package com.maodouchat.server.repository

import com.maodouchat.server.model.MessageResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 幂等重试判定：同 client message id 的重试在元数据一致时认、
// 密文不同也认（PREKEY -> SIGNAL 是正常重试），明文按字节比对。
// 生产侧见 MessageIdempotencyPolicy。
private val json243 = Json { ignoreUnknownKeys = true }

private fun matchesOracle243(
    existing: MessageResponse?,
    senderId: String,
    chatId: String,
    content: String,
    type: String,
    sealedSender: Boolean,
): Boolean = existing != null &&
    existing.senderId == senderId &&
    existing.chatId == chatId &&
    existing.type == type &&
    existing.sealedSender == sealedSender &&
    equivalentContentOracle243(existing.content, content, type)

private fun equivalentContentOracle243(existing: String, retry: String, outerType: String): Boolean {
    if (existing == retry) return true
    val left = stableEncryptedMetadataOracle243(existing, outerType)
    val right = stableEncryptedMetadataOracle243(retry, outerType)
    if (left != null || right != null) return left != null && left == right
    if (looksLikeKnownEncryptedEnvelopeOracle243(existing) || looksLikeKnownEncryptedEnvelopeOracle243(retry)) {
        return false
    }
    return existing == retry
}

private fun stableEncryptedMetadataOracle243(content: String, outerType: String): String? {
    if (content.length > 2_750_000) return null
    val root = parseObjectOracle243(content) ?: return null
    val algorithm = when {
        "algorithm" in root -> root.stringValue243("algorithm")
        root["entries"] is JsonArray && root.stringValue243("payloadType") != null -> "signal-multi-device-v1"
        "ciphertext" in root && root.stringValue243("payloadType") != null -> "signal-v2"
        else -> null
    }
    return when (algorithm) {
        "signal-multi-device-v1" -> stableMultiOracle243(root, outerType)
        "signal-v2" -> stableSingleOracle243(root, outerType)
        "signal-sender-key-v1" -> stableSenderKeyOracle243(root, outerType)
        "signal-sender-key-distribution-v1" -> stableDistributionOracle243(root, outerType)
        else -> null
    }
}

private fun stableMultiOracle243(root: JsonObject, outerType: String): String? {
    if (root.stringValueOrDefault243("algorithm", "signal-multi-device-v1") != "signal-multi-device-v1") return null
    if (root.intValueOrDefault243("version", 3) != 3) return null
    val senderDeviceId = root.intValueOrDefault243("senderDeviceId", 1)?.takeIf(::isValidDeviceIdOracle243) ?: return null
    val payloadType = root.stringValue243("payloadType")?.takeIf { it == outerType } ?: return null
    val targets = stableTargetsOracle243(root) ?: return null
    return listOf("multi", "3", senderDeviceId.toString(), payloadType, targets).joinToString("\u0000")
}

private fun stableSingleOracle243(root: JsonObject, outerType: String): String? {
    if (root.stringValueOrDefault243("algorithm", "signal-v2") != "signal-v2") return null
    if (root.intValueOrDefault243("version", 2) != 2) return null
    val senderDeviceId = root.intValueOrDefault243("senderDeviceId", 1)?.takeIf(::isValidDeviceIdOracle243) ?: return null
    val recipientDeviceId = root.intValueOrDefault243("recipientDeviceId", 1)?.takeIf(::isValidDeviceIdOracle243) ?: return null
    val payloadType = root.stringValue243("payloadType")?.takeIf { it == outerType } ?: return null
    if (!root.hasValidCiphertext243() || !root.hasValidOptionalCiphertextType243()) return null
    return listOf("single", "2", senderDeviceId.toString(), recipientDeviceId.toString(), payloadType).joinToString("\u0000")
}

private fun stableSenderKeyOracle243(root: JsonObject, outerType: String): String? {
    if (root.stringValue243("algorithm") != "signal-sender-key-v1") return null
    if (root.intValue243("version") != 1) return null
    val groupId = root.nonBlankString243("groupId") ?: return null
    val epoch = root.longValue243("epoch")?.takeIf { it > 0L } ?: return null
    val senderDeviceId = root.intValue243("senderDeviceId")?.takeIf(::isValidDeviceIdOracle243) ?: return null
    val distributionId = root.nonBlankString243("distributionId") ?: return null
    val payloadType = root.stringValue243("payloadType")?.takeIf { it == outerType } ?: return null
    if (!root.hasValidCiphertext243()) return null
    return listOf("sender-key", groupId, epoch.toString(), senderDeviceId.toString(), distributionId, payloadType).joinToString("\u0000")
}

private fun stableDistributionOracle243(root: JsonObject, outerType: String): String? {
    if (outerType != "SK_DIST") return null
    if (root.stringValue243("algorithm") != "signal-sender-key-distribution-v1") return null
    if (root.intValue243("version") != 1) return null
    val groupId = root.nonBlankString243("groupId") ?: return null
    val epoch = root.longValue243("epoch")?.takeIf { it > 0L } ?: return null
    val senderDeviceId = root.intValue243("senderDeviceId")?.takeIf(::isValidDeviceIdOracle243) ?: return null
    val distributionId = root.nonBlankString243("distributionId") ?: return null
    val distributionMessage = root.stringValue243("distributionMessage")?.takeIf { it.isValidBase64Oracle243() } ?: return null
    return listOf("sender-key-distribution", groupId, epoch.toString(), senderDeviceId.toString(), distributionId, distributionMessage).joinToString("\u0000")
}

private fun stableTargetsOracle243(root: JsonObject): String? {
    val entries = root["entries"] as? JsonArray ?: return null
    if (entries.isEmpty()) return null
    val allowDefaultDevice = entries.size == 1
    val targets = mutableListOf<String>()
    entries.forEach { element ->
        val entry = element as? JsonObject ?: return null
        val userId = if ("recipientUserId" in entry) {
            entry.nonBlankString243("recipientUserId") ?: return null
        } else {
            null
        }
        val deviceId = if ("recipientDeviceId" in entry) {
            entry.intValue243("recipientDeviceId")?.takeIf(::isValidDeviceIdOracle243) ?: return null
        } else {
            if (!allowDefaultDevice) return null
            1
        }
        if (!entry.hasValidCiphertext243() || !entry.hasValidOptionalCiphertextType243()) return null
        val userTarget = userId?.let { "${it.length}:${it}" } ?: "-"
        targets += "$userTarget#$deviceId"
    }
    return targets.sorted().joinToString(";")
}

private fun looksLikeKnownEncryptedEnvelopeOracle243(content: String): Boolean {
    val root = parseObjectOracle243(content) ?: return false
    val algorithm = root.stringValue243("algorithm")
    if (algorithm in setOf("signal-multi-device-v1", "signal-v2", "signal-sender-key-v1", "signal-sender-key-distribution-v1")) return true
    val payloadType = root.stringValue243("payloadType") ?: return false
    return payloadType.isNotBlank() && (root["entries"] is JsonArray || "ciphertext" in root)
}

private fun parseObjectOracle243(content: String): JsonObject? {
    val trimmed = content.trim()
    if (!trimmed.startsWith('{')) return null
    return runCatching { json243.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
}

private fun JsonObject.stringValue243(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.nonBlankString243(name: String): String? =
    stringValue243(name)?.takeIf(String::isNotBlank)

private fun JsonObject.intValue243(name: String): Int? {
    val value = this[name] as? JsonPrimitive ?: return null
    return value.takeUnless { it.isString }?.content?.toIntOrNull()
}

private fun JsonObject.longValue243(name: String): Long? {
    val value = this[name] as? JsonPrimitive ?: return null
    return value.takeUnless { it.isString }?.content?.toLongOrNull()
}

private fun JsonObject.stringValueOrDefault243(name: String, default: String): String? =
    if (name in this) stringValue243(name) else default

private fun JsonObject.intValueOrDefault243(name: String, default: Int): Int? =
    if (name in this) intValue243(name) else default

private fun JsonObject.hasValidCiphertext243(): Boolean =
    stringValue243("ciphertext")?.isValidBase64Oracle243() == true

private fun JsonObject.hasValidOptionalCiphertextType243(): Boolean =
    "ciphertextType" !in this || stringValue243("ciphertextType") in setOf("prekey", "signal", "unknown")

private fun String.isValidBase64Oracle243(): Boolean {
    if (isEmpty() || length % 4 != 0) return false
    val paddingStart = indexOf('=').let { if (it < 0) length else it }
    if (length - paddingStart > 2) return false
    return indices.all { index ->
        val char = this[index]
        if (index < paddingStart) {
            char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '+' || char == '/'
        } else {
            char == '='
        }
    }
}

private fun isValidDeviceIdOracle243(value: Int): Boolean = value in 1..255

private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

private fun randomB64(random: Random, bytes: Int = 8): String =
    b64(ByteArray(bytes) { random.nextInt(256).toByte() })

private fun multiEnvelope243(
    senderDeviceId: Int = 1,
    payloadType: String = "TEXT",
    entries: List<String>,
    algorithm: String? = "signal-multi-device-v1",
    version: Int? = 3,
): String = buildString {
    append("{")
    if (algorithm != null) append("\"algorithm\":\"$algorithm\",")
    if (version != null) append("\"version\":$version,")
    append("\"senderDeviceId\":$senderDeviceId,")
    append("\"payloadType\":\"$payloadType\",")
    append("\"entries\":[${entries.joinToString(",")}]")
    append("}")
}

private fun entry243(userId: String?, deviceId: Int?, ciphertext: String, type: String? = "signal"): String = buildString {
    append("{")
    if (userId != null) append("\"recipientUserId\":\"$userId\",")
    if (deviceId != null) append("\"recipientDeviceId\":$deviceId,")
    append("\"ciphertext\":\"$ciphertext\"")
    if (type != null) append(",\"ciphertextType\":\"$type\"")
    append("}")
}

private fun singleEnvelope243(
    senderDeviceId: Int = 1,
    recipientDeviceId: Int = 2,
    payloadType: String = "TEXT",
    ciphertext: String,
    type: String? = "signal",
    algorithm: String? = "signal-v2",
    version: Int? = 2,
): String = buildString {
    append("{")
    if (algorithm != null) append("\"algorithm\":\"$algorithm\",")
    if (version != null) append("\"version\":$version,")
    append("\"senderDeviceId\":$senderDeviceId,")
    append("\"recipientDeviceId\":$recipientDeviceId,")
    append("\"payloadType\":\"$payloadType\",")
    append("\"ciphertext\":\"$ciphertext\"")
    if (type != null) append(",\"ciphertextType\":\"$type\"")
    append("}")
}

private fun senderKeyEnvelope243(
    groupId: String = "g1",
    epoch: Long = 5,
    senderDeviceId: Int = 1,
    distributionId: String = "d1",
    payloadType: String = "TEXT",
    ciphertext: String,
    algorithm: String? = "signal-sender-key-v1",
    version: Int? = 1,
): String = buildString {
    append("{")
    if (algorithm != null) append("\"algorithm\":\"$algorithm\",")
    if (version != null) append("\"version\":$version,")
    append("\"groupId\":\"$groupId\",")
    append("\"epoch\":$epoch,")
    append("\"senderDeviceId\":$senderDeviceId,")
    append("\"distributionId\":\"$distributionId\",")
    append("\"payloadType\":\"$payloadType\",")
    append("\"ciphertext\":\"$ciphertext\"")
    append("}")
}

private fun distributionEnvelope243(
    groupId: String = "g1",
    epoch: Long = 5,
    senderDeviceId: Int = 1,
    distributionId: String = "d1",
    distributionMessage: String,
    algorithm: String? = "signal-sender-key-distribution-v1",
    version: Int? = 1,
): String = buildString {
    append("{")
    if (algorithm != null) append("\"algorithm\":\"$algorithm\",")
    if (version != null) append("\"version\":$version,")
    append("\"groupId\":\"$groupId\",")
    append("\"epoch\":$epoch,")
    append("\"senderDeviceId\":$senderDeviceId,")
    append("\"distributionId\":\"$distributionId\",")
    append("\"distributionMessage\":\"$distributionMessage\"")
    append("}")
}

private fun randomContent243(random: Random): Pair<String, String> {
    val type = if (random.nextInt(10) == 0) "SK_DIST" else listOf("TEXT", "IMAGE", "FILE").random(random)
    val content = when (random.nextInt(10)) {
        in 0..2 -> "hello " + List(random.nextInt(0, 12)) { ('a'..'z').random(random) }.joinToString("")
        3 -> multiEnvelope243(
            senderDeviceId = random.nextInt(0, 4),
            payloadType = type,
            entries = List(random.nextInt(1, 4)) {
                entry243(
                    userId = if (random.nextBoolean()) "u${random.nextInt(1, 5)}" else null,
                    deviceId = if (random.nextBoolean()) random.nextInt(0, 4) else null,
                    ciphertext = randomB64(random),
                    type = listOf("signal", "prekey", "unknown", "bogus", null).random(random),
                )
            },
            algorithm = listOf("signal-multi-device-v1", "signal-multi-device-v1", "signal-v2", null).random(random),
            version = listOf(3, 3, 2, null).random(random),
        )
        4, 5 -> singleEnvelope243(
            senderDeviceId = random.nextInt(0, 4),
            recipientDeviceId = random.nextInt(0, 4),
            payloadType = type,
            ciphertext = randomB64(random),
            type = listOf("signal", "prekey", "unknown", "bogus", null).random(random),
            algorithm = listOf("signal-v2", "signal-v2", "signal-multi-device-v1", null).random(random),
            version = listOf(2, 2, 3, null).random(random),
        )
        6 -> senderKeyEnvelope243(
            groupId = if (random.nextBoolean()) "g${random.nextInt(1, 3)}" else "",
            epoch = random.nextLong(-1, 8),
            senderDeviceId = random.nextInt(0, 4),
            distributionId = if (random.nextBoolean()) "d${random.nextInt(1, 3)}" else "",
            payloadType = type,
            ciphertext = randomB64(random),
        )
        7 -> distributionEnvelope243(
            groupId = if (random.nextBoolean()) "g${random.nextInt(1, 3)}" else "",
            epoch = random.nextLong(-1, 8),
            senderDeviceId = random.nextInt(0, 4),
            distributionId = if (random.nextBoolean()) "d${random.nextInt(1, 3)}" else "",
            distributionMessage = if (random.nextBoolean()) randomB64(random) else "not-base64!!",
        )
        8 -> listOf(
            "{\"algorithm\":\"signal-v2\",\"version\":2,\"payloadType\":\"$type\"}",
            "{\"algorithm\":\"nope\",\"payloadType\":\"$type\",\"ciphertext\":\"${randomB64(random)}\"}",
            "[1,2,3]",
            "not json at all",
            "{\"payloadType\":\"$type\",\"ciphertext\":\"${randomB64(random)}\"}",
            "{\"algorithm\":5,\"payloadType\":\"$type\",\"ciphertext\":\"${randomB64(random)}\"}",
        ).random(random)
        else -> "{\"algorithm\":\"signal-v2\",\"version\":2,\"senderDeviceId\":1,\"recipientDeviceId\":2,\"payloadType\":\"$type\",\"ciphertext\":\"${randomB64(random)}\",\"ciphertextType\":\"signal\"}"
    }
    return content to type
}

private fun swapCiphertext243(content: String, random: Random): String {
    // 只换密文字段的值，其余逐字不动：多设备换首个条目的 ciphertext，单设备换顶层 ciphertext。
    val fresh = randomB64(random)
    val entryAt = content.indexOf("\"ciphertext\":\"")
    if (entryAt < 0) return content
    val valueAt = entryAt + "\"ciphertext\":\"".length
    val endAt = content.indexOf('"', valueAt)
    if (endAt < 0) return content
    return content.substring(0, valueAt) + fresh + content.substring(endAt)
}

class MessageIdempotencyPolicyFuzzTest {

    @Test
    fun randomMatchesAgainstOracle() {
        val random = Random(24301)
        val senders = listOf("alice", "bob", "carol")
        val chats = listOf("chat-1", "chat-2")
        repeat(300) {
            val (existingContent, type) = randomContent243(random)
            val existing = if (random.nextInt(10) == 0) {
                null
            } else {
                MessageResponse(
                    id = "m${random.nextInt(1000)}",
                    chatId = chats.random(random),
                    senderId = senders.random(random),
                    content = existingContent,
                    type = type,
                    timestamp = random.nextLong(1_000_000),
                    sealedSender = random.nextBoolean(),
                )
            }
            val retryContent = when (random.nextInt(10)) {
                in 0..3 -> existingContent
                in 4..6 -> swapCiphertext243(existingContent, random)
                else -> randomContent243(random).first
            }
            val senderId = if (existing != null && random.nextInt(10) < 8) existing.senderId else senders.random(random)
            val chatId = if (existing != null && random.nextInt(10) < 8) existing.chatId else chats.random(random)
            val retryType = if (existing != null && random.nextInt(10) < 8) existing.type else type
            val sealed = if (existing != null && random.nextInt(10) < 8) existing.sealedSender else random.nextBoolean()
            assertEquals(
                matchesOracle243(existing, senderId, chatId, retryContent, retryType, sealed),
                MessageIdempotencyPolicy.matches(existing, senderId, chatId, retryContent, retryType, sealed),
            )
        }
    }

    @Test
    fun encryptedRetrySameMetadataDifferentCiphertext() {
        val base = singleEnvelope243(ciphertext = randomB64(Random(1)))
        val retry = swapCiphertext243(base, Random(2))
        assertTrue(retry != base)
        val existing = MessageResponse("m1", "chat-1", "alice", base, "TEXT", 1000L)
        assertTrue(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", retry, "TEXT", false))
        val changedType = singleEnvelope243(ciphertext = randomB64(Random(3)), type = "prekey")
        assertTrue(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", changedType, "TEXT", false))
        val changedDevice = singleEnvelope243(recipientDeviceId = 3, ciphertext = randomB64(Random(4)))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", changedDevice, "TEXT", false))
        val multi = multiEnvelope243(entries = listOf(entry243("u1", 1, randomB64(Random(5))), entry243("u2", 2, randomB64(Random(6)))))
        val multiRetry = multiEnvelope243(entries = listOf(entry243("u2", 2, randomB64(Random(7))), entry243("u1", 1, randomB64(Random(8)))))
        val multiExisting = MessageResponse("m2", "chat-1", "alice", multi, "TEXT", 1000L)
        assertTrue(MessageIdempotencyPolicy.matches(multiExisting, "alice", "chat-1", multiRetry, "TEXT", false))
        val dist = distributionEnvelope243(distributionMessage = randomB64(Random(9)))
        val distRetry = distributionEnvelope243(distributionMessage = randomB64(Random(10)))
        val distExisting = MessageResponse("m3", "chat-1", "alice", dist, "SK_DIST", 1000L)
        assertFalse(MessageIdempotencyPolicy.matches(distExisting, "alice", "chat-1", distRetry, "SK_DIST", false))
    }

    @Test
    fun fieldMismatchAlwaysFalse() {
        val existing = MessageResponse("m1", "chat-1", "alice", "hello", "TEXT", 1000L, sealedSender = true)
        assertFalse(MessageIdempotencyPolicy.matches(null, "alice", "chat-1", "hello", "TEXT", true))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "bob", "chat-1", "hello", "TEXT", true))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-2", "hello", "TEXT", true))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", "hello", "IMAGE", true))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", "hello", "TEXT", false))
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", "other", "TEXT", true))
        assertTrue(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", "hello", "TEXT", true))
    }

    @Test
    fun knownEnvelopeButInvalidNeverMatches() {
        val bad = "{\"algorithm\":\"signal-v2\",\"version\":2,\"payloadType\":\"TEXT\"}"
        val existing = MessageResponse("m1", "chat-1", "alice", bad, "TEXT", 1000L)
        val other = "{\"algorithm\":\"signal-v2\",\"version\":2,\"payloadType\":\"TEXT\",\"ciphertext\":\"${randomB64(Random(11))}\"}"
        assertFalse(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", other, "TEXT", false))
        assertTrue(MessageIdempotencyPolicy.matches(existing, "alice", "chat-1", bad, "TEXT", false))
        val plain = MessageResponse("m2", "chat-1", "alice", "plain text", "TEXT", 1000L)
        assertFalse(MessageIdempotencyPolicy.matches(plain, "alice", "chat-1", "plain text!", "TEXT", false))
        val overlong = "x".repeat(2_750_001)
        val overExisting = MessageResponse("m3", "chat-1", "alice", overlong, "TEXT", 1000L)
        assertTrue(MessageIdempotencyPolicy.matches(overExisting, "alice", "chat-1", overlong, "TEXT", false))
        assertFalse(MessageIdempotencyPolicy.matches(overExisting, "alice", "chat-1", "x".repeat(2_750_000), "TEXT", false))
    }
}
