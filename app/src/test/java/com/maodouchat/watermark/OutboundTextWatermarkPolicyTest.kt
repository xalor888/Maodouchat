package com.maodouchat.watermark

import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.core.watermark.TextWatermarkFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OutboundTextWatermarkPolicyTest {

    private val testKey = ByteArray(32) { i -> (i + 7).toByte() }
    private val fixedNow = 1_766_359_122_000L

    @Test
    fun `disabled by default leaves body verbatim and skips keyProvider`() {
        var keyCalls = 0
        val policy = OutboundTextWatermarkPolicy(
            keyProvider = {
                keyCalls += 1
                testKey
            },
            keyId = "w1-default",
            clock = { fixedNow },
        )
        val original = "你好，这是一条明文消息"
        assertEquals(original, policy.embed(original, MessageType.TEXT, "user-1"))
        assertEquals(original, policy.embed(original, MessageType.MARKDOWN, "user-1"))
        assertEquals(0, keyCalls)
        assertEquals(original, OutboundTextWatermarkPolicy.Disabled.embed(original, MessageType.TEXT, "user-1"))
    }

    @Test
    fun `enabled with valid key embeds decodable mw1 payload for TEXT and MARKDOWN`() {
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { testKey },
            keyId = "w1-aabbccdd",
            clock = { fixedNow },
        )
        for (type in listOf(MessageType.TEXT, MessageType.MARKDOWN)) {
            val original = if (type == MessageType.TEXT) "想曰消息级水印测试" else "**加粗** 文本"
            val embedded = policy.embed(original, type, "alice-42")
            assertNotEquals(original, embedded, "embedded body must carry zero-width frame for $type")
            assertTrue(embedded.startsWith(original))
            assertTrue(embedded.contains(TextWatermarkFormat.REVERSIBLE_START))
            assertTrue(embedded.contains(TextWatermarkFormat.REVERSIBLE_END))

            val extracted = TextWatermarkDecoder.extractReversible(embedded, testKey)
            assertNotNull(extracted)
            assertEquals(
                ReversiblePayload(
                    senderId = "alice-42",
                    timestampMs = fixedNow,
                    keyId = "w1-aabbccdd",
                ),
                extracted,
            )
            assertEquals(original, TextWatermarkDecoder.stripZeroWidth(embedded))
        }
    }

    @Test
    fun `missing or empty key returns original body without throwing`() {
        val original = "密钥缺失也必须正常发送"
        val nullKeyPolicy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { null },
            keyId = "w1-null",
            clock = { fixedNow },
        )
        val emptyKeyPolicy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { ByteArray(0) },
            keyId = "w1-empty",
            clock = { fixedNow },
        )
        assertEquals(original, nullKeyPolicy.embed(original, MessageType.TEXT, "alice"))
        assertEquals(original, emptyKeyPolicy.embed(original, MessageType.TEXT, "alice"))
    }

    @Test
    fun `keyProvider throwing exception returns original body without throwing`() {
        val original = "取密钥异常不得阻塞发送"
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { error("keystore unavailable") },
            keyId = "w1-boom",
            clock = { fixedNow },
        )
        assertEquals(original, policy.embed(original, MessageType.TEXT, "alice"))
    }

    @Test
    fun `encoder error on oversized payload returns original body without throwing`() {
        val original = "载荷超长必须回退原文"
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { testKey },
            keyId = "w1-oversize",
            clock = { fixedNow },
        )
        // MAX_PAYLOAD_BYTES is 128; long senderId guarantees TextWatermarkEncoder throws IllegalArgumentException
        val hugeSenderId = "u".repeat(160)
        assertEquals(original, policy.embed(original, MessageType.TEXT, hugeSenderId))
    }

    @Test
    fun `non text and non markdown types return original body verbatim`() {
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { testKey },
            keyId = "w1-types",
            clock = { fixedNow },
        )
        val body = "non-text-payload"
        val skippedTypes = MessageType.entries.filterNot {
            it == MessageType.TEXT || it == MessageType.MARKDOWN
        }
        assertTrue(skippedTypes.isNotEmpty())
        for (type in skippedTypes) {
            assertEquals(body, policy.embed(body, type, "alice"), "type=$type must not be watermarked")
        }
    }

    @Test
    fun `blank senderId or blank keyId returns original body verbatim`() {
        val original = "空标识回退原文"
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { testKey },
            keyId = "w1-ok",
            clock = { fixedNow },
        )
        val blankKeyIdPolicy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { testKey },
            keyId = "   ",
            clock = { fixedNow },
        )
        assertEquals(original, policy.embed(original, MessageType.TEXT, " "))
        assertEquals(original, blankKeyIdPolicy.embed(original, MessageType.TEXT, "alice"))
    }
}
