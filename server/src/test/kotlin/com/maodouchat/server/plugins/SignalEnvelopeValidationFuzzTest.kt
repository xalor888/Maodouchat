package com.maodouchat.server.plugins

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Signal 信封校验族的逐条复述：解析、算法分派、三类信封、
// sender-key 外观正则、群人类载荷。生产侧见 SignalEnvelopeValidation.kt。
private val envelopeJson238 = Json

internal fun parseEnvelopeObject238(content: String): JsonObject? {
    val trimmed = content.trim()
    if (!trimmed.startsWith("{")) return null
    return runCatching { envelopeJson238.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
}

private fun JsonObject.str238(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int238(key: String): Int? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.takeUnless { it.isString }?.content?.toIntOrNull()
}

private fun JsonObject.long238(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.takeUnless { it.isString }?.content?.toLongOrNull()
}

private fun JsonObject.intOrDefault238(key: String, default: Int): Int? =
    if (key in this) int238(key) else default

private fun JsonObject.strOrDefault238(key: String, default: String): String? =
    if (key in this) str238(key) else default

private fun JsonObject.nonBlank238(key: String): Boolean = !str238(key).isNullOrBlank()

private fun String.base64Ok238(): Boolean {
    if (isEmpty() || length % 4 != 0) return false
    val padAt = indexOf('=').let { if (it < 0) length else it }
    if (length - padAt > 2) return false
    for (i in indices) {
        val c = this[i]
        val ok = if (i < padAt) {
            c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/'
        } else {
            c == '='
        }
        if (!ok) return false
    }
    return true
}

private fun JsonObject.cipherOk238(): Boolean = str238("ciphertext")?.base64Ok238() == true

private fun Int?.deviceOk238(): Boolean = this != null && this in 1..255

private fun JsonObject.deviceOk238(key: String): Boolean = int238(key).deviceOk238()

private fun multiEnvelopeOk238(envelope: JsonObject, type: String): Boolean {
    if (envelope.strOrDefault238("algorithm", SIGNAL_MULTI_DEVICE_ALGORITHM) != SIGNAL_MULTI_DEVICE_ALGORITHM) return false
    if (envelope.intOrDefault238("version", 3) != 3) return false
    if (!envelope.intOrDefault238("senderDeviceId", 1).deviceOk238()) return false
    if (envelope.str238("payloadType") != type) return false
    val entries = envelope["entries"] as? JsonArray ?: return false
    if (entries.isEmpty()) return false
    val singleEntry = entries.size == 1
    return entries.all { element ->
        val entry = element as? JsonObject ?: return@all false
        val userOk = "recipientUserId" !in entry || entry.nonBlank238("recipientUserId")
        val deviceOk = if ("recipientDeviceId" !in entry) singleEntry else entry.deviceOk238("recipientDeviceId")
        userOk && deviceOk && entry.cipherOk238()
    }
}

private fun singleEnvelopeOk238(envelope: JsonObject, type: String): Boolean =
    envelope.strOrDefault238("algorithm", SIGNAL_SINGLE_DEVICE_ALGORITHM) == SIGNAL_SINGLE_DEVICE_ALGORITHM &&
        envelope.intOrDefault238("version", 2) == 2 &&
        envelope.intOrDefault238("senderDeviceId", 1).deviceOk238() &&
        ("recipientDeviceId" !in envelope || envelope.deviceOk238("recipientDeviceId")) &&
        envelope.str238("payloadType") == type &&
        envelope.cipherOk238()

private fun senderKeyEnvelopeOk238(envelope: JsonObject, type: String): Boolean =
    envelope.str238("algorithm") == SENDER_KEY_ALGORITHM &&
        envelope.int238("version") == 1 &&
        envelope.nonBlank238("groupId") &&
        (envelope.long238("epoch") ?: 0L) > 0L &&
        envelope.int238("senderDeviceId").deviceOk238() &&
        envelope.nonBlank238("distributionId") &&
        envelope.str238("payloadType") == type &&
        envelope.cipherOk238()

private fun wireAlgorithm238(envelope: JsonObject): String? {
    if ("algorithm" in envelope) return envelope.str238("algorithm")
    return when {
        envelope["entries"] is JsonArray -> SIGNAL_MULTI_DEVICE_ALGORITHM
        "ciphertext" in envelope -> SIGNAL_SINGLE_DEVICE_ALGORITHM
        else -> null
    }
}

internal fun largeTextWireEnvelopeOracle238(content: String, type: String): Boolean {
    val envelope = parseEnvelopeObject238(content) ?: return false
    return when (wireAlgorithm238(envelope)) {
        SIGNAL_MULTI_DEVICE_ALGORITHM -> multiEnvelopeOk238(envelope, type)
        SIGNAL_SINGLE_DEVICE_ALGORITHM -> singleEnvelopeOk238(envelope, type)
        SENDER_KEY_ALGORITHM -> senderKeyEnvelopeOk238(envelope, type)
        else -> false
    }
}

private val senderKeyField238 = Regex("\"algorithm\"\\s*:\\s*\"signal-sender-key-v1\"")
private val distributionField238 = Regex("\"algorithm\"\\s*:\\s*\"signal-sender-key-distribution-v1\"")
private val multiField238 = Regex("\"algorithm\"\\s*:\\s*\"signal-multi-device-v1\"")
private val skDistField238 = Regex("\"payloadType\"\\s*:\\s*\"SK_DIST\"")

private fun String.objectLike238(): Boolean = firstOrNull { !it.isWhitespace() } == '{'

internal fun looksLikeSenderKeyEnvelopeOracle238(content: String): Boolean =
    content.objectLike238() && senderKeyField238.containsMatchIn(content)

internal fun looksLikeDistributionEnvelopeOracle238(content: String): Boolean =
    content.objectLike238() && distributionField238.containsMatchIn(content)

internal fun looksLikeEncryptedDistributionEnvelopeOracle238(content: String): Boolean {
    if (!content.objectLike238() || !multiField238.containsMatchIn(content) || !skDistField238.containsMatchIn(content)) return false
    val envelope = parseEnvelopeObject238(content) ?: return false
    val entries = envelope["entries"] as? JsonArray ?: return false
    return envelope.str238("algorithm") == SIGNAL_MULTI_DEVICE_ALGORITHM &&
        envelope.str238("payloadType") == "SK_DIST" &&
        entries.isNotEmpty()
}

internal fun groupHumanPayloadOracle238(content: String, type: String): Boolean {
    if (type == "SK_DIST") {
        return looksLikeDistributionEnvelopeOracle238(content) ||
            looksLikeEncryptedDistributionEnvelopeOracle238(content)
    }
    return looksLikeSenderKeyEnvelopeOracle238(content) || looksLikeDistributionEnvelopeOracle238(content)
}

class SignalEnvelopeValidationFuzzTest {

    private fun randomEnvelopeJson(random: Random): String {
        val fields = mutableListOf<String>()
        val sep = if (random.nextBoolean()) ": " else ":"
        val comma = if (random.nextBoolean()) ", " else ","
        fun put(key: String, raw: String) {
            if (random.nextInt(10) < 8) fields += "\"$key\"$sep$raw"
        }
        when (random.nextInt(7)) {
            0 -> put("algorithm", "\"signal-v2\"")
            1 -> put("algorithm", "\"signal-multi-device-v1\"")
            2 -> put("algorithm", "\"signal-sender-key-v1\"")
            3 -> put("algorithm", "\"signal-sender-key-distribution-v1\"")
            4 -> put("algorithm", "\"bogus\"")
            5 -> put("algorithm", "3")
            else -> Unit
        }
        when (random.nextInt(7)) {
            0 -> put("version", "2")
            1 -> put("version", "3")
            2 -> put("version", "1")
            3 -> put("version", "\"2\"")
            4 -> put("version", "2.0")
            5 -> put("version", "99")
            else -> Unit
        }
        when (random.nextInt(7)) {
            0 -> put("senderDeviceId", "1")
            1 -> put("senderDeviceId", "2")
            2 -> put("senderDeviceId", "255")
            3 -> put("senderDeviceId", "0")
            4 -> put("senderDeviceId", "256")
            5 -> put("senderDeviceId", "\"1\"")
            else -> Unit
        }
        when (random.nextInt(5)) {
            0 -> put("recipientDeviceId", "1")
            1 -> put("recipientDeviceId", "2")
            2 -> put("recipientDeviceId", "0")
            3 -> put("recipientDeviceId", "300")
            else -> Unit
        }
        when (random.nextInt(6)) {
            0 -> put("payloadType", "\"TEXT\"")
            1 -> put("payloadType", "\"MARKDOWN\"")
            2 -> put("payloadType", "\"SK_DIST\"")
            3 -> put("payloadType", "\"IMAGE\"")
            4 -> put("payloadType", "\"\"")
            else -> Unit
        }
        when (random.nextInt(7)) {
            0 -> put("ciphertext", "\"aGVsbG8=\"")
            1 -> put("ciphertext", "\"d29ybGQ=\"")
            2 -> put("ciphertext", "\"!!!\"")
            3 -> put("ciphertext", "\"aGVsbG8\"")
            4 -> put("ciphertext", "\"\"")
            5 -> put("ciphertext", "42")
            else -> Unit
        }
        when (random.nextInt(4)) {
            0 -> put("ciphertextType", "\"signal\"")
            1 -> put("ciphertextType", "\"prekey\"")
            2 -> put("ciphertextType", "\"weird\"")
            else -> Unit
        }
        when (random.nextInt(5)) {
            0 -> put("groupId", "\"g1\"")
            1 -> put("groupId", "\"\"")
            2 -> put("groupId", "\"g-9\"")
            else -> Unit
        }
        when (random.nextInt(5)) {
            0 -> put("epoch", "1")
            1 -> put("epoch", "0")
            2 -> put("epoch", "-5")
            3 -> put("epoch", "\"1\"")
            else -> Unit
        }
        when (random.nextInt(4)) {
            0 -> put("distributionId", "\"d1\"")
            1 -> put("distributionId", "\"\"")
            else -> Unit
        }
        when (random.nextInt(5)) {
            0 -> fields += "\"entries\":[]"
            1 -> fields += "\"entries\":[{\"recipientUserId\":\"bob\",\"recipientDeviceId\":2,\"ciphertext\":\"aGVsbG8=\"}]"
            2 -> fields += "\"entries\":[{\"ciphertext\":\"aGVsbG8=\"}]"
            3 -> fields += "\"entries\":[{\"recipientDeviceId\":0,\"ciphertext\":\"aGVsbG8=\"}]"
            else -> Unit
        }
        if (random.nextInt(10) == 0) fields += "\"pad\":\"${"x".repeat(random.nextInt(0, 30))}\""
        val body = fields.joinToString(comma)
        val lead = if (random.nextInt(5) == 0) "  " else ""
        val tail = if (random.nextInt(5) == 0) "\n" else ""
        return when (random.nextInt(10)) {
            0 -> lead + "{" + body + "," // 尾逗号：非法 JSON
            1 -> lead + "{" + body // 缺右括号
            2 -> lead + body + "}" // 缺左括号
            3 -> lead + "{" + body + "}" + "garbage"
            else -> lead + "{" + body + "}" + tail
        }
    }

    @Test
    fun `large text wire envelope agrees on seeded random json`() {
        val random = Random(238001)
        repeat(300) { i ->
            val content = randomEnvelopeJson(random)
            val type = listOf("TEXT", "MARKDOWN", "SK_DIST", "IMAGE")[random.nextInt(4)]
            assertEquals(
                largeTextWireEnvelopeOracle238(content, type),
                isValidLargeTextWireEnvelope(content, type),
                "iteration $i type=$type content=$content",
            )
        }
    }

    @Test
    fun `sender key lookalikes agree on seeded random text`() {
        val random = Random(238002)
        val fragments = listOf(
            "\"algorithm\": \"signal-sender-key-v1\"",
            "\"algorithm\":\"signal-sender-key-v1\"",
            "\"algorithm\" :  \"signal-sender-key-v1\"",
            "\"algorithm\": \"signal-sender-key-distribution-v1\"",
            "\"algorithm\":\"signal-sender-key-distribution-v1\"",
            "\"algorithm\": \"signal-multi-device-v1\"",
            "\"algorithm\": \"signal-sender-key-v2\"",
            "\"algorithm\":\"signal-sender-key-v1x\"",
            "\"xalgorithm\": \"signal-sender-key-v1\"",
            "\"payloadType\": \"SK_DIST\"",
            "\"payloadType\":\"SK_DIST\"",
            "\"payloadType\": \"TEXT\"",
            "hello",
            "",
        )
        repeat(200) { i ->
            val head = if (random.nextBoolean()) "  " else if (random.nextBoolean()) "\n" else ""
            val frag = fragments[random.nextInt(fragments.size)]
            val extra = if (random.nextBoolean()) ", \"entries\":[{\"ciphertext\":\"aGVsbG8=\"}]" else ""
            val content = when (random.nextInt(4)) {
                0 -> head + "{" + frag + extra + "}"
                1 -> head + frag
                2 -> head + "x{" + frag + "}"
                else -> head + "{" + frag + "}"
            }
            assertEquals(
                looksLikeSenderKeyEnvelopeOracle238(content),
                looksLikeSenderKeyEnvelope(content),
                "senderKey iteration $i content=$content",
            )
            assertEquals(
                looksLikeDistributionEnvelopeOracle238(content),
                looksLikeSenderKeyDistributionEnvelope(content),
                "distribution iteration $i content=$content",
            )
            assertEquals(
                looksLikeEncryptedDistributionEnvelopeOracle238(content),
                looksLikeEncryptedSenderKeyDistributionEnvelope(content),
                "encryptedDistribution iteration $i content=$content",
            )
        }
    }

    @Test
    fun `group human payload agrees on seeded random shapes`() {
        val random = Random(238003)
        repeat(200) { i ->
            val type = listOf("TEXT", "SK_DIST", "IMAGE")[random.nextInt(3)]
            val content = randomEnvelopeJson(random)
            assertEquals(
                groupHumanPayloadOracle238(content, type),
                isValidGroupHumanPayload(content, type),
                "iteration $i type=$type content=$content",
            )
        }
    }

    @Test
    fun `pinned envelope shapes`() {
        val single = "{\"algorithm\":\"signal-v2\",\"version\":2,\"senderDeviceId\":1,\"payloadType\":\"TEXT\",\"ciphertext\":\"aGVsbG8=\"}"
        assertTrue(isValidLargeTextWireEnvelope(single, "TEXT"))
        assertFalse(isValidLargeTextWireEnvelope(single, "MARKDOWN"))
        assertFalse(isValidLargeTextWireEnvelope(single.replace("\"aGVsbG8=\"", "\"!!!\""), "TEXT"))
        assertFalse(isValidLargeTextWireEnvelope(single.replace("\"ciphertext\":\"aGVsbG8=\"", ""), "TEXT"))
        // 算法缺省 + ciphertext 在场 → 推断单设备；缺省 version/deviceId 取默认值。
        val compact = "{\"ciphertext\":\"aGVsbG8=\",\"payloadType\":\"TEXT\"}"
        assertTrue(isValidLargeTextWireEnvelope(compact, "TEXT"))
        // 算法缺省 + entries 在场 → 推断多设备；单条目可省 recipientDeviceId。
        val multiCompact = "{\"entries\":[{\"ciphertext\":\"aGVsbG8=\"}],\"payloadType\":\"TEXT\"}"
        assertTrue(isValidLargeTextWireEnvelope(multiCompact, "TEXT"))
        // 多条目必须逐条带合法 recipientDeviceId。
        val multiTwo = "{\"algorithm\":\"signal-multi-device-v1\",\"version\":3,\"senderDeviceId\":1,\"payloadType\":\"TEXT\",\"entries\":[{\"ciphertext\":\"aGVsbG8=\"},{\"ciphertext\":\"d29ybGQ=\"}]}"
        assertFalse(isValidLargeTextWireEnvelope(multiTwo, "TEXT"))
        // sender-key：version 必须恰为 1 且 epoch > 0。
        val senderKey = "{\"algorithm\":\"signal-sender-key-v1\",\"version\":1,\"groupId\":\"g1\",\"epoch\":5,\"senderDeviceId\":2,\"distributionId\":\"d1\",\"payloadType\":\"TEXT\",\"ciphertext\":\"aGVsbG8=\"}"
        assertTrue(isValidLargeTextWireEnvelope(senderKey, "TEXT"))
        assertFalse(isValidLargeTextWireEnvelope(senderKey.replace("\"epoch\":5", "\"epoch\":0"), "TEXT"))
        assertFalse(isValidLargeTextWireEnvelope(senderKey.replace("\"version\":1", "\"version\":2"), "TEXT"))
        // 外观：只有首个非空白字符是 { 才算对象。
        assertTrue(looksLikeSenderKeyEnvelope("  {\"algorithm\": \"signal-sender-key-v1\"}"))
        assertFalse(looksLikeSenderKeyEnvelope("x{\"algorithm\": \"signal-sender-key-v1\"}"))
        assertFalse(looksLikeSenderKeyEnvelope("{\"algorithm\": \"signal-sender-key-v2\"}"))
        // 群人类载荷：SK_DIST 走分发外观；普通类型走 sender-key 外观。
        assertTrue(isValidGroupHumanPayload("{\"algorithm\":\"signal-sender-key-distribution-v1\"}", "SK_DIST"))
        assertTrue(isValidGroupHumanPayload("{\"algorithm\":\"signal-sender-key-v1\"}", "TEXT"))
        assertFalse(isValidGroupHumanPayload("hello", "TEXT"))
        assertFalse(isValidGroupHumanPayload("{\"algorithm\":\"signal-sender-key-v1\"}", "SK_DIST"))
    }
}
