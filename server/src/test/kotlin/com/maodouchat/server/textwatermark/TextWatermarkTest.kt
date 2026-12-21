package com.maodouchat.server.textwatermark

import com.maodouchat.core.watermark.computeHmacSha256
import com.maodouchat.core.watermark.watermarkJson
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextWatermarkTest {

    private val keyV1 = "test-secret-key-v1-for-maodouchat".toByteArray(Charsets.UTF_8)
    private val keyV2 = "test-secret-key-v2-for-maodouchat".toByteArray(Charsets.UTF_8)
    private val samplePayload = ReversiblePayload(
        senderId = "u_1001",
        timestampMs = 1_766_305_432_000L,
        keyId = "k1",
    )

    // ------------------------------------------------------------------
    // 模式 A：可逆隐藏载荷往返与多密钥
    // ------------------------------------------------------------------

    @Test
    fun reversibleRoundTripSingleKeyAndKeyResolver() {
        val plain = "你好，这是一条普通的想曰消息。"
        val watermarked = TextWatermarkEncoder.embedReversible(plain, samplePayload, keyV1)

        assertTrue(watermarked.startsWith(plain))
        assertTrue(watermarked.length > plain.length)

        val extractedSingle = TextWatermarkDecoder.extractReversible(watermarked, keyV1)
        assertEquals(samplePayload, extractedSingle)

        val keys = mapOf("k1" to keyV1, "k2" to keyV2)
        val extractedByKid = TextWatermarkDecoder.extractReversible(watermarked) { kid -> keys[kid] }
        assertEquals(samplePayload, extractedByKid)

        assertNull(TextWatermarkDecoder.extractReversible(watermarked, keyV2))
        assertNull(TextWatermarkDecoder.extractReversible(watermarked) { null })
        assertNull(TextWatermarkDecoder.extractReversible(watermarked, ByteArray(0)))
    }

    @Test
    fun reversibleStripRemovesWatermarkAndRestoresOriginal() {
        val plain = "今天天气真不错 🚀\n我们晚上见！"
        val watermarked = TextWatermarkEncoder.embedReversible(plain, samplePayload, keyV1)

        assertEquals(plain, TextWatermarkDecoder.stripZeroWidth(watermarked))
        assertEquals(plain, TextWatermarkEncoder.strip(watermarked))
        assertNull(TextWatermarkDecoder.extractReversible(TextWatermarkDecoder.stripZeroWidth(watermarked), keyV1))
    }

    // ------------------------------------------------------------------
    // 模式 A：篡改与畸形输入防护
    // ------------------------------------------------------------------

    @Test
    fun tamperedPayloadReturnsNull() {
        val watermarked = TextWatermarkEncoder.embedReversible("正文", samplePayload, keyV1)
        val startIdx = watermarked.lastIndexOf(TextWatermarkFormat.REVERSIBLE_START) +
            TextWatermarkFormat.REVERSIBLE_START.length

        // 翻转载荷区域内的一个位（跳过头部 6 字节 = 48 bit）
        val flipPos = startIdx + 60
        val tampered = flipZeroWidthBit(watermarked, flipPos)

        assertNull(TextWatermarkDecoder.extractReversible(tampered, keyV1))
        assertNull(TextWatermarkDecoder.extractReversible(tampered) { keyV1 })
    }

    @Test
    fun tamperedTagReturnsNull() {
        val watermarked = TextWatermarkEncoder.embedReversible("正文", samplePayload, keyV1)
        val endIdx = watermarked.lastIndexOf(TextWatermarkFormat.REVERSIBLE_END)

        // 翻转 tag 末尾的一个位
        val tampered = flipZeroWidthBit(watermarked, endIdx - 3)

        assertNull(TextWatermarkDecoder.extractReversible(tampered, keyV1))
        assertNull(TextWatermarkDecoder.extractReversible(tampered) { keyV1 })
    }

    @Test
    fun malformedFramesNeverThrowAndReturnNull() {
        val watermarked = TextWatermarkEncoder.embedReversible("abc", samplePayload, keyV1)

        // 1. 截断结束定界符
        val truncatedEnd = watermarked.dropLast(1)
        assertNull(TextWatermarkDecoder.extractReversible(truncatedEnd, keyV1))

        // 2. 在零宽数据段内插入可见字符
        val startIdx = watermarked.lastIndexOf(TextWatermarkFormat.REVERSIBLE_START) +
            TextWatermarkFormat.REVERSIBLE_START.length
        val corruptedInner = watermarked.substring(0, startIdx + 10) + "X" + watermarked.substring(startIdx + 10)
        assertNull(TextWatermarkDecoder.extractReversible(corruptedInner, keyV1))

        // 3. 错误协议版本号（mw/2）
        val badVersionFrame = ByteArray(TextWatermarkFormat.HEADER_BYTES_SIZE + 2 + TextWatermarkFormat.TAG_LENGTH_BYTES)
        "mw/2|".toByteArray(Charsets.US_ASCII).copyInto(badVersionFrame, 0)
        badVersionFrame[5] = 2
        val badVersionText = "hi" + ZeroWidthCodec.encodeFrame(
            Base32Codec.encode(badVersionFrame),
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
        )
        assertNull(TextWatermarkDecoder.extractReversible(badVersionText, keyV1))

        // 4. payloadLen 与帧实际长度不匹配（伪造超长长度 128）
        val mismatchFrame = ByteArray(TextWatermarkFormat.HEADER_BYTES_SIZE + 10 + TextWatermarkFormat.TAG_LENGTH_BYTES)
        "mw/1|".toByteArray(Charsets.US_ASCII).copyInto(mismatchFrame, 0)
        mismatchFrame[5] = TextWatermarkFormat.MAX_PAYLOAD_BYTES.toByte()
        val mismatchText = "hi" + ZeroWidthCodec.encodeFrame(
            Base32Codec.encode(mismatchFrame),
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
        )
        assertNull(TextWatermarkDecoder.extractReversible(mismatchText, keyV1))

        // 5. 合法 HMAC 但非法 JSON 字节
        val badJson = "{not-json".toByteArray(Charsets.UTF_8)
        val badJsonFrame = buildRawReversibleFrame(badJson, keyV1)
        val badJsonText = ZeroWidthCodec.encodeFrame(
            Base32Codec.encode(badJsonFrame),
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
        )
        assertNull(TextWatermarkDecoder.extractReversible(badJsonText, keyV1))

        // 6. 合法 HMAC 但非法 UTF-8 字节序列
        val badUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
        val badUtf8Text = ZeroWidthCodec.encodeFrame(
            Base32Codec.encode(buildRawReversibleFrame(badUtf8, keyV1)),
            TextWatermarkFormat.REVERSIBLE_START,
            TextWatermarkFormat.REVERSIBLE_END,
        )
        assertNull(TextWatermarkDecoder.extractReversible(badUtf8Text, keyV1))

        // 7. 纯噪声文本、空串、仅定界符
        assertNull(TextWatermarkDecoder.extractReversible("", keyV1))
        assertNull(TextWatermarkDecoder.extractReversible("plain text", keyV1))
        assertNull(
            TextWatermarkDecoder.extractReversible(
                TextWatermarkFormat.REVERSIBLE_START + TextWatermarkFormat.REVERSIBLE_END,
                keyV1,
            )
        )
    }

    @Test
    fun corruptedLatestFrameDoesNotFallBackToEarlierValidFrame() {
        val first = TextWatermarkEncoder.embedReversible("msg", samplePayload, keyV1)
        val second = TextWatermarkEncoder.embedReversible(first, samplePayload.copy(senderId = "u_2002"), keyV1)
        val endIdx = second.lastIndexOf(TextWatermarkFormat.REVERSIBLE_END)
        val tamperedSecond = flipZeroWidthBit(second, endIdx - 2)

        assertNull(TextWatermarkDecoder.extractReversible(tamperedSecond, keyV1))
    }

    // ------------------------------------------------------------------
    // 边界文本：空串 / 零宽开头结尾 / 中文 / emoji / 换行
    // ------------------------------------------------------------------

    @Test
    fun edgeCasePlainTextsRoundTrip() {
        val cases = listOf(
            "",
            "\u200B前置零宽",
            "\u200D\u2060前置组合零宽",
            "后置零宽\u200B",
            "后置非连接符\u200C",
            "\u200B双端零宽\u200C",
            "中文 + English + 🚀🎉\n第二行\r\n第三行",
            "家庭 emoji 👨‍👩‍👧‍👦 与中文混排",
        )

        for (plain in cases) {
            val watermarkedA = TextWatermarkEncoder.embedReversible(plain, samplePayload, keyV1)
            assertEquals(samplePayload, TextWatermarkDecoder.extractReversible(watermarkedA, keyV1), "Mode A failed for: [$plain]")
            assertEquals(
                TextWatermarkFormat.stripZeroWidth(plain),
                TextWatermarkDecoder.stripZeroWidth(watermarkedA),
                "Strip mismatch for Mode A: [$plain]",
            )
            assertNull(TextWatermarkDecoder.extractReversible(TextWatermarkDecoder.stripZeroWidth(watermarkedA), keyV1))

            val marker = TextWatermarkEncoder.deriveInvisibleMarker(keyV1, "m-1", "u_1001")
            val watermarkedB = TextWatermarkEncoder.embedInvisibleToken(plain, marker)
            assertTrue(TextWatermarkDecoder.hasInvisibleMarker(watermarkedB, marker), "Mode B failed for: [$plain]")
            assertEquals(
                TextWatermarkFormat.stripZeroWidth(plain),
                TextWatermarkDecoder.stripZeroWidth(watermarkedB),
                "Strip mismatch for Mode B: [$plain]",
            )
            assertFalse(TextWatermarkDecoder.hasInvisibleMarker(TextWatermarkDecoder.stripZeroWidth(watermarkedB), marker))
        }
    }

    // ------------------------------------------------------------------
    // 模式 B：不可见溯源标记
    // ------------------------------------------------------------------

    @Test
    fun invisibleMarkerMatchesRejectsWrongAndRespectsStrip() {
        val plain = "这是一段需要溯源的文本"
        val marker = TextWatermarkEncoder.deriveInvisibleMarker(keyV1, messageId = "msg_42", senderId = "u_1001")
        val otherMarkerSameMsg = TextWatermarkEncoder.deriveInvisibleMarker(keyV2, messageId = "msg_42", senderId = "u_1001")
        val otherMarkerDiffMsg = TextWatermarkEncoder.deriveInvisibleMarker(keyV1, messageId = "msg_43", senderId = "u_1001")

        assertEquals(TextWatermarkFormat.DEFAULT_MARKER_BYTES, marker.size)
        val embedded = TextWatermarkEncoder.embedInvisibleToken(plain, marker)

        assertTrue(TextWatermarkDecoder.hasInvisibleMarker(embedded, marker))
        assertFalse(TextWatermarkDecoder.hasInvisibleMarker(embedded, otherMarkerSameMsg))
        assertFalse(TextWatermarkDecoder.hasInvisibleMarker(embedded, otherMarkerDiffMsg))
        assertFalse(TextWatermarkDecoder.hasInvisibleMarker(embedded, ByteArray(0)))
        assertFalse(TextWatermarkDecoder.hasInvisibleMarker(plain, marker))

        val extracted = TextWatermarkDecoder.extractInvisibleMarker(embedded)
        assertNotNull(extracted)
        assertContentEquals(marker, extracted)

        val stripped = TextWatermarkDecoder.stripZeroWidth(embedded)
        assertEquals(plain, stripped)
        assertFalse(TextWatermarkDecoder.hasInvisibleMarker(stripped, marker))
    }

    @Test
    fun invisibleMarkerRejectsInvalidLengths() {
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedInvisibleToken("hi", ByteArray(0))
        }
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedInvisibleToken("hi", ByteArray(TextWatermarkFormat.MAX_MARKER_BYTES + 1))
        }
        val maxMarker = ByteArray(TextWatermarkFormat.MAX_MARKER_BYTES) { (it * 7).toByte() }
        val embedded = TextWatermarkEncoder.embedInvisibleToken("hi", maxMarker)
        assertTrue(TextWatermarkDecoder.hasInvisibleMarker(embedded, maxMarker))
    }

    @Test
    fun modeAAndModeBCoexistWithoutInterference() {
        val plain = "双水印共存消息"
        val marker = TextWatermarkEncoder.deriveInvisibleMarker(keyV1, "msg_99", "u_1001")
        val withBoth = TextWatermarkEncoder.embedInvisibleToken(
            TextWatermarkEncoder.embedReversible(plain, samplePayload, keyV1),
            marker,
        )

        assertEquals(samplePayload, TextWatermarkDecoder.extractReversible(withBoth, keyV1))
        assertTrue(TextWatermarkDecoder.hasInvisibleMarker(withBoth, marker))
        assertEquals(plain, TextWatermarkDecoder.stripZeroWidth(withBoth))
    }

    // ------------------------------------------------------------------
    // 载荷长度上限与 Base32 严格性
    // ------------------------------------------------------------------

    @Test
    fun oversizedPayloadRejectedOnEncodeAndExactLimitAccepted() {
        // 固定开销：{"id":"","ts":0,"kid":"k"} = 26 字节，故 senderId = 102 字节时恰好 128 字节
        val exactPayload = ReversiblePayload(
            senderId = "a".repeat(102),
            timestampMs = 0L,
            keyId = "k",
        )
        val exactJson = watermarkJson.encodeToString(ReversiblePayload.serializer(), exactPayload)
        assertEquals(TextWatermarkFormat.MAX_PAYLOAD_BYTES, exactJson.toByteArray(Charsets.UTF_8).size)

        val encodedExact = TextWatermarkEncoder.embedReversible("limit", exactPayload, keyV1)
        assertEquals(exactPayload, TextWatermarkDecoder.extractReversible(encodedExact, keyV1))

        val tooLongPayload = exactPayload.copy(senderId = "a".repeat(103))
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("limit", tooLongPayload, keyV1)
        }

        // 多字节中文载荷同样按 UTF-8 字节数而非字符数校验
        val tooLongChinese = ReversiblePayload(
            senderId = "测".repeat(40), // 120 字节 > 128 - 26
            timestampMs = 0L,
            keyId = "k",
        )
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("中文超长", tooLongChinese, keyV1)
        }
    }

    @Test
    fun invalidPayloadFieldsRejectedOnEncode() {
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("hi", samplePayload.copy(senderId = " "), keyV1)
        }
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("hi", samplePayload.copy(keyId = ""), keyV1)
        }
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("hi", samplePayload.copy(timestampMs = -1L), keyV1)
        }
        assertFailsWith<IllegalArgumentException> {
            TextWatermarkEncoder.embedReversible("hi", samplePayload, ByteArray(0))
        }
    }

    @Test
    fun base32RejectsIllegalCharactersLengthsAndNonZeroPaddingBits() {
        // 往返多种长度
        for (len in 1..40) {
            val bytes = ByteArray(len) { (it * 31 + len).toByte() }
            val encoded = Base32Codec.encode(bytes)
            val decoded = Base32Codec.decode(encoded)
            assertNotNull(decoded)
            assertContentEquals(bytes, decoded)
        }

        // 非法字符（0/1/8/9/小写/padding/空格/中文）
        assertNull(Base32Codec.decode(""))
        assertNull(Base32Codec.decode("ABCD0189"))
        assertNull(Base32Codec.decode("abcd"))
        assertNull(Base32Codec.decode("MZXW6==="))
        assertNull(Base32Codec.decode("MZXW 6"))
        assertNull(Base32Codec.decode("测试"))

        // 非法无 padding 长度（mod 8 ∈ {1, 3, 6}）
        assertNull(Base32Codec.decode("A"))
        assertNull(Base32Codec.decode("AAA"))
        assertNull(Base32Codec.decode("AAAAAA"))

        // 末尾存在非零未用位（1 字节 0x00 应编码为 "AA"，改为 "AB" 后最低 2 bit 为 01 != 0）
        val zeroByteEncoded = Base32Codec.encode(byteArrayOf(0x00))
        assertEquals("AA", zeroByteEncoded)
        assertNotEquals(null, Base32Codec.decode("AA"))
        assertNull(Base32Codec.decode("AB"))
    }

    // ------------------------------------------------------------------
    // 辅助函数
    // ------------------------------------------------------------------

    private fun flipZeroWidthBit(text: String, index: Int): String {
        val ch = text[index]
        val flipped = when (ch) {
            TextWatermarkFormat.ZW_BIT_ZERO -> TextWatermarkFormat.ZW_BIT_ONE
            TextWatermarkFormat.ZW_BIT_ONE -> TextWatermarkFormat.ZW_BIT_ZERO
            else -> error("Expected zero-width bit at index $index, got U+${ch.code.toString(16)}")
        }
        return text.substring(0, index) + flipped + text.substring(index + 1)
    }

    private fun buildRawReversibleFrame(payloadBytes: ByteArray, key: ByteArray): ByteArray {
        val tag = computeHmacSha256(key, payloadBytes).copyOf(TextWatermarkFormat.TAG_LENGTH_BYTES)
        val frame = ByteArray(
            TextWatermarkFormat.HEADER_BYTES_SIZE + payloadBytes.size + TextWatermarkFormat.TAG_LENGTH_BYTES
        )
        TextWatermarkFormat.VERSION_BYTES.copyInto(frame, 0)
        frame[4] = TextWatermarkFormat.FIELD_SEPARATOR_BYTE
        frame[5] = payloadBytes.size.toByte()
        payloadBytes.copyInto(frame, 6)
        tag.copyInto(frame, 6 + payloadBytes.size)
        return frame
    }
}
