package com.maodouchat.server.textwatermark

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * 纯文本消息水印解码器（协议版本 `mw/1`）。
 *
 * 所有解码函数对畸形输入、非法 Base32 字符、篡改载荷/tag、长度越界与缺失定界符均**不抛异常**，
 * 统一返回 `null` 或 `false`。HMAC 标签与溯源标记比对一律使用 [MessageDigest.isEqual] 做常量时间比较。
 *
 * ## 诚实声明（局限性）
 * 本解码器依赖零宽 Unicode 载体，**不承诺抗主动裁剪**：一旦文本经过零宽字符剥离
 * （例如 [stripZeroWidth] 或平台侧规范化），提取将返回 `null` / `false`。
 */
object TextWatermarkDecoder {
    /**
     * 从 [text] 中提取并验证模式 A 可逆隐藏水印载荷（单密钥场景）。
     *
     * 先定位模式 A 零宽帧并做 Base32 解码与帧结构校验，再用 [MessageDigest.isEqual]
     * 以常量时间校验 `HMAC-SHA256(key, payloadBytes)` 前 16 字节，**验签通过后**才解析 JSON。
     */
    fun extractReversible(text: String, key: ByteArray): ReversiblePayload? {
        if (text.isEmpty() || key.isEmpty()) return null
        return try {
            val (payloadBytes, actualTag) = decodeReversibleFrame(text) ?: return null
            val expectedTag = computeHmacSha256(key, payloadBytes).copyOf(TextWatermarkFormat.TAG_LENGTH_BYTES)
            if (!MessageDigest.isEqual(actualTag, expectedTag)) return null
            parseAndValidatePayload(payloadBytes)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 从 [text] 中提取并验证模式 A 可逆隐藏水印载荷（多密钥 / `kid` 派生场景）。
     *
     * 先校验帧长度与严格 UTF-8 JSON 结构以取出 `kid`，再调用 [keyResolver] 获取对应密钥
     * 并用 [MessageDigest.isEqual] 常量时间校验 HMAC；任何步骤失败均返回 `null`。
     */
    fun extractReversible(
        text: String,
        keyResolver: (kid: String) -> ByteArray?,
    ): ReversiblePayload? {
        if (text.isEmpty()) return null
        return try {
            val (payloadBytes, actualTag) = decodeReversibleFrame(text) ?: return null
            val payload = parseAndValidatePayload(payloadBytes) ?: return null
            val key = keyResolver(payload.keyId) ?: return null
            if (key.isEmpty()) return null
            val expectedTag = computeHmacSha256(key, payloadBytes).copyOf(TextWatermarkFormat.TAG_LENGTH_BYTES)
            if (!MessageDigest.isEqual(actualTag, expectedTag)) return null
            payload
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 判断 [text] 末尾是否携带与 [expectedMarker] 匹配的模式 B 不可见溯源标记。
     * 比较使用 [MessageDigest.isEqual]（常量时间）。
     */
    fun hasInvisibleMarker(text: String, expectedMarker: ByteArray): Boolean {
        if (text.isEmpty() || expectedMarker.isEmpty() || expectedMarker.size > TextWatermarkFormat.MAX_MARKER_BYTES) {
            return false
        }
        val actual = extractInvisibleMarker(text) ?: return false
        return MessageDigest.isEqual(actual, expectedMarker)
    }

    /**
     * 提取 [text] 中的模式 B 原始 marker 字节；缺失或格式错误时返回 `null`。
     */
    fun extractInvisibleMarker(text: String): ByteArray? {
        if (text.isEmpty()) return null
        return try {
            val base32 = ZeroWidthCodec.extractLastFrame(
                text = text,
                startSentinel = TextWatermarkFormat.TOKEN_START,
                endSentinel = TextWatermarkFormat.TOKEN_END,
                maxBits = TextWatermarkFormat.MAX_TOKEN_ZWC_BITS,
            ) ?: return null
            val decoded = Base32Codec.decode(base32) ?: return null
            if (decoded.isEmpty() || decoded.size > TextWatermarkFormat.MAX_MARKER_BYTES) return null
            decoded
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 移除文本中的所有零宽/不可见格式控制字符（参见 [TextWatermarkFormat.ZERO_WIDTH_CHARS]）。
     */
    fun stripZeroWidth(text: String): String = TextWatermarkFormat.stripZeroWidth(text)

    private fun decodeReversibleFrame(text: String): Pair<ByteArray, ByteArray>? {
        val base32 = ZeroWidthCodec.extractLastFrame(
            text = text,
            startSentinel = TextWatermarkFormat.REVERSIBLE_START,
            endSentinel = TextWatermarkFormat.REVERSIBLE_END,
            maxBits = TextWatermarkFormat.MAX_REVERSIBLE_ZWC_BITS,
        ) ?: return null

        val frame = Base32Codec.decode(base32) ?: return null
        val minSize = TextWatermarkFormat.HEADER_BYTES_SIZE + 1 + TextWatermarkFormat.TAG_LENGTH_BYTES
        if (frame.size < minSize || frame.size > TextWatermarkFormat.MAX_REVERSIBLE_FRAME_BYTES) {
            return null
        }

        val versionBytes = TextWatermarkFormat.VERSION_BYTES
        for (i in versionBytes.indices) {
            if (frame[i] != versionBytes[i]) return null
        }
        if (frame[versionBytes.size] != TextWatermarkFormat.FIELD_SEPARATOR_BYTE) return null

        val payloadLen = frame[versionBytes.size + 1].toInt() and 0xFF
        if (payloadLen !in 1..TextWatermarkFormat.MAX_PAYLOAD_BYTES) return null

        val expectedFrameSize = TextWatermarkFormat.HEADER_BYTES_SIZE + payloadLen + TextWatermarkFormat.TAG_LENGTH_BYTES
        if (frame.size != expectedFrameSize) return null

        val payloadStart = TextWatermarkFormat.HEADER_BYTES_SIZE
        val payloadEnd = payloadStart + payloadLen
        val payloadBytes = frame.copyOfRange(payloadStart, payloadEnd)
        val tag = frame.copyOfRange(payloadEnd, frame.size)
        return payloadBytes to tag
    }

    private fun parseAndValidatePayload(payloadBytes: ByteArray): ReversiblePayload? {
        val utf8 = decodeUtf8Strict(payloadBytes) ?: return null
        val payload = watermarkJson.decodeFromString(ReversiblePayload.serializer(), utf8)
        if (payload.senderId.isBlank() || payload.keyId.isBlank() || payload.timestampMs < 0L) {
            return null
        }
        return payload
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }
}
