package com.maodouchat.server.plugins

import com.maodouchat.server.model.MessageResponse
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 服务端校验族的逐条复述：口令、邮箱掩码、消息载荷（含大文本信封与
// 群人类载荷分支）、帖子/评论载荷、幂等重试。生产侧见 Validation.kt。
private fun validPasswordOracle238(password: String): Boolean =
    password.length >= MIN_PASSWORD_LENGTH &&
        password.toByteArray(Charsets.UTF_8).size <= MAX_PASSWORD_BYTES &&
        !password.all { it == password[0] }

private fun maskEmailOracle238(email: String): String {
    val trimmed = email.trim()
    val at = trimmed.indexOf('@')
    if (at <= 0) return if (trimmed.isEmpty()) "" else "${trimmed[0]}***"
    val local = trimmed.substring(0, at)
    val head = local.first()
    val tail = if (local.length >= 3) local.last().toString() else ""
    return "$head" + "*".repeat(maxOf(3, local.length - 1)) + tail + trimmed.substring(at)
}

private fun validMessagePayloadOracle238(
    content: String,
    type: String,
    id: String?,
    requireGroupSenderKey: Boolean = false,
): Boolean {
    if (type !in ALLOWED_MESSAGE_TYPES) return false
    if (content.isBlank()) return false
    if (id != null && !CLIENT_MESSAGE_ID_REGEX.matches(id)) return false
    val maxLength = when (type) {
        "IMAGE", "GIF", "VOICE", "VIDEO", "FILE" -> MAX_MEDIA_CONTENT_LENGTH
        "STICKER", "LOCATION" -> MAX_STICKER_WIRE_CONTENT_LENGTH
        else -> MAX_TEXT_WIRE_CONTENT_LENGTH
    }
    if (type == "TEXT" || type == "MARKDOWN") {
        if (content.length > MAX_TEXT_WIRE_CONTENT_LENGTH) return false
        if (content.length > MAX_TEXT_CONTENT_LENGTH && !largeTextWireEnvelopeOracle238(content, type)) return false
    }
    if (content.length > maxLength) return false
    if (requireGroupSenderKey && !groupHumanPayloadOracle238(content, type)) return false
    return true
}

private fun validPostPayloadOracle238(content: String, imageUrls: List<String>, visibility: String): Boolean {
    if (content.isBlank() && imageUrls.isEmpty()) return false
    if (content.length > MAX_POST_CONTENT_LENGTH) return false
    if (imageUrls.size > MAX_POST_IMAGES) return false
    if (imageUrls.size != imageUrls.distinct().size) return false
    if (imageUrls.any { it.isBlank() || it.length > MAX_POST_IMAGE_URL_LENGTH }) return false
    return isValidPostVisibility(visibility)
}

private fun validCommentPayloadOracle238(content: String): Boolean =
    content.isNotBlank() && content.length <= MAX_COMMENT_CONTENT_LENGTH

class ServerValidationFuzzTest {

    private fun randomPassword(random: Random): String {
        val alphabet = "aAbB019!é😀 \t"
        val length = random.nextInt(0, 90)
        if (random.nextInt(8) == 0) return "a".repeat(length)
        return buildString {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private fun randomEmail(random: Random): String {
        val locals = listOf("", "a", "ab", "abc", "abcd", "john.doe", "x@y", "é", "a b", "long-local-name-99")
        val domains = listOf("", "@example.com", "@", "@b", "@xn--xample-9ua.com", "example.com")
        val lead = if (random.nextBoolean()) " " else ""
        val tail = if (random.nextBoolean()) " " else ""
        return lead + locals[random.nextInt(locals.size)] + domains[random.nextInt(domains.size)] + tail
    }

    private fun randomText(random: Random, maxLength: Int): String {
        val alphabet = "abcXYZ019 !.,\té\u00a0\u2007\u202f\n"
        val length = random.nextInt(0, maxLength + 1)
        return buildString {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private fun randomId(random: Random): String? {
        return when (random.nextInt(6)) {
            0 -> null
            1 -> "msg_" + "a".repeat(random.nextInt(0, 96))
            2 -> ""
            3 -> "a".repeat(101)
            4 -> "a b/c"
            else -> "é-" + random.nextInt(100)
        }
    }

    @Test
    fun `password and email mask agree on seeded random inputs`() {
        val random = Random(238101)
        repeat(250) { i ->
            val password = randomPassword(random)
            assertEquals(validPasswordOracle238(password), isValidPassword(password), "password iteration $i: $password")
            val email = randomEmail(random)
            assertEquals(maskEmailOracle238(email), maskEmail(email), "email iteration $i: $email")
        }
    }

    @Test
    fun `message payload agrees on seeded random inputs`() {
        val random = Random(238102)
        val types = (ALLOWED_MESSAGE_TYPES + listOf("", "text", "TEXT ", "AUDIO", "VOICE_NOTE")).toList()
        repeat(300) { i ->
            val type = types[random.nextInt(types.size)]
            val content = when (random.nextInt(5)) {
                0 -> randomText(random, 100)
                1 -> " ".repeat(random.nextInt(0, 5))
                2 -> randomText(random, 17_000)
                else -> randomText(random, 1000)
            }
            val id = randomId(random)
            val requireGroupSenderKey = random.nextBoolean()
            assertEquals(
                validMessagePayloadOracle238(content, type, id, requireGroupSenderKey),
                isValidMessagePayload(content, type, id, requireGroupSenderKey),
                "iteration $i type=$type id=$id requireGroupSenderKey=$requireGroupSenderKey contentLen=${content.length}",
            )
        }
    }

    @Test
    fun `post and comment payloads agree on seeded random inputs`() {
        val random = Random(238103)
        val visibilities = listOf("PUBLIC", "CONTACTS", "PRIVATE", "public", "", "FRIENDS")
        repeat(250) { i ->
            val content = randomText(random, 2100)
            val urlCount = random.nextInt(0, 12)
            val urls = List(urlCount) {
                when (random.nextInt(5)) {
                    0 -> ""
                    1 -> "https://img.example.com/" + "x".repeat(random.nextInt(0, 510))
                    2 -> "https://img.example.com/dup"
                    else -> "https://img.example.com/" + random.nextInt(1000)
                }
            }
            val visibility = visibilities[random.nextInt(visibilities.size)]
            assertEquals(
                validPostPayloadOracle238(content, urls, visibility),
                isValidPostPayload(content, urls, visibility),
                "post iteration $i visibility=$visibility urls=$urlCount contentLen=${content.length}",
            )
            assertEquals(
                visibility in ALLOWED_POST_VISIBILITIES,
                isValidPostVisibility(visibility),
                "visibility iteration $i",
            )
            val comment = randomText(random, 900)
            assertEquals(
                validCommentPayloadOracle238(comment),
                isValidCommentPayload(comment),
                "comment iteration $i contentLen=${comment.length}",
            )
        }
    }

    @Test
    fun `pinned payload boundaries and idempotency shapes`() {
        // 边界长度：类型上限恰好通过、超一即拒。
        assertTrue(isValidMessagePayload("x".repeat(16_384), "TEXT", null))
        assertFalse(isValidMessagePayload("x".repeat(16_385), "TEXT", null))
        assertFalse(isValidMessagePayload("x".repeat(512_001), "TEXT", null))
        assertTrue(isValidMessagePayload("x".repeat(65_536), "STICKER", null))
        assertFalse(isValidMessagePayload("x".repeat(65_537), "STICKER", null))
        assertTrue(isValidMessagePayload("x".repeat(2_750_000), "IMAGE", null))
        assertFalse(isValidMessagePayload("x".repeat(2_750_001), "IMAGE", null))
        assertTrue(isValidMessagePayload("x".repeat(512_000), "SK_DIST", null))
        assertFalse(isValidMessagePayload("x".repeat(512_001), "SK_DIST", null))
        // 超长大文本 + 合法单设备信封才放行。
        val single = "{\"algorithm\":\"signal-v2\",\"version\":2,\"senderDeviceId\":1,\"payloadType\":\"TEXT\",\"ciphertext\":\"aGVsbG8=\",\"pad\":\"${"x".repeat(16_500)}\"}"
        assertTrue(isValidMessagePayload(single, "TEXT", null))
        assertFalse(isValidMessagePayload(single.replace("\"aGVsbG8=\"", "\"!!!\""), "TEXT", null))
        // 群人类载荷分支：TEXT 要 sender-key 外观，SK_DIST 要分发外观。
        assertTrue(isValidMessagePayload("{\"algorithm\":\"signal-sender-key-v1\"}", "TEXT", null, requireGroupSenderKey = true))
        assertFalse(isValidMessagePayload("hello", "TEXT", null, requireGroupSenderKey = true))
        assertTrue(isValidMessagePayload("{\"algorithm\":\"signal-sender-key-distribution-v1\"}", "SK_DIST", null, requireGroupSenderKey = true))
        assertFalse(isValidMessagePayload("{\"algorithm\":\"signal-sender-key-v1\"}", "SK_DIST", null, requireGroupSenderKey = true))
        // 帖子：空内容 + 空图拒；空内容 + 一图过；9 图过、10 图拒；重复图拒。
        assertFalse(isValidPostPayload("", emptyList(), "PUBLIC"))
        assertTrue(isValidPostPayload("", listOf("https://img.example.com/1"), "PUBLIC"))
        assertTrue(isValidPostPayload("x".repeat(2000), emptyList(), "PRIVATE"))
        assertFalse(isValidPostPayload("x".repeat(2001), emptyList(), "PUBLIC"))
        assertTrue(isValidPostPayload("hi", List(9) { "https://img.example.com/$it" }, "CONTACTS"))
        assertFalse(isValidPostPayload("hi", List(10) { "https://img.example.com/$it" }, "PUBLIC"))
        assertFalse(isValidPostPayload("hi", listOf("https://img.example.com/1", "https://img.example.com/1"), "PUBLIC"))
        assertFalse(isValidPostPayload("hi", listOf("https://img.example.com/" + "x".repeat(501)), "PUBLIC"))
        assertFalse(isValidCommentPayload(""))
        assertFalse(isValidCommentPayload(" ".repeat(10)))
        assertTrue(isValidCommentPayload("x".repeat(800)))
        assertFalse(isValidCommentPayload("x".repeat(801)))
        // 幂等：同元数据换密文仍认作同一条；换设备、丢密文、换明文都不认。
        val singleA = "{\"algorithm\":\"signal-v2\",\"version\":2,\"senderDeviceId\":1,\"recipientDeviceId\":2,\"payloadType\":\"TEXT\",\"ciphertext\":\"aGVsbG8=\"}"
        val singleB = singleA.replace("aGVsbG8=", "d29ybGQ=")
        val singleC = singleA.replace("\"senderDeviceId\":1", "\"senderDeviceId\":3")
        val singleD = "{\"algorithm\":\"signal-v2\",\"version\":2,\"senderDeviceId\":1,\"recipientDeviceId\":2,\"payloadType\":\"TEXT\"}"
        fun existing(content: String) = MessageResponse(
            id = "m1", chatId = "c1", senderId = "u1", content = content, type = "TEXT",
            timestamp = 1L, sealedSender = false,
        )
        assertTrue(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", singleB, "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", singleC, "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", singleD, "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", "hello", "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(null, "u1", "c1", singleA, "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u2", "c1", singleB, "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", singleB, "MARKDOWN", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing(singleA), "u1", "c1", singleB, "TEXT", true))
        assertTrue(isMatchingIdempotentMessageRetry(existing("hello"), "u1", "c1", "hello", "TEXT", false))
        assertFalse(isMatchingIdempotentMessageRetry(existing("hello"), "u1", "c1", "hellx", "TEXT", false))
        // 多设备：条目换序仍认作同一条（目标集合已排序）。
        val multiA = "{\"algorithm\":\"signal-multi-device-v1\",\"version\":3,\"senderDeviceId\":1,\"payloadType\":\"TEXT\",\"entries\":[{\"recipientUserId\":\"bob\",\"recipientDeviceId\":2,\"ciphertext\":\"aGVsbG8=\"},{\"recipientUserId\":\"alice\",\"recipientDeviceId\":1,\"ciphertext\":\"d29ybGQ=\"}]}"
        val multiB = "{\"algorithm\":\"signal-multi-device-v1\",\"version\":3,\"senderDeviceId\":1,\"payloadType\":\"TEXT\",\"entries\":[{\"recipientUserId\":\"alice\",\"recipientDeviceId\":1,\"ciphertext\":\"d29ybGQ=\"},{\"recipientUserId\":\"bob\",\"recipientDeviceId\":2,\"ciphertext\":\"aGVsbG8=\"}]}"
        assertTrue(isMatchingIdempotentMessageRetry(existing(multiA), "u1", "c1", multiB, "TEXT", false))
    }
}
