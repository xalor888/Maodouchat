package com.maodouchat.server.textwatermark

/**
 * 纯文本消息水印编码器（协议版本 `mw/1`）。
 *
 * 支持两种模式：
 * - **模式 A（可逆载荷）**：[embedReversible] 将 `{"id","ts","kid"}` 的紧凑 JSON 附加
 *   HMAC-SHA256 前 16 字节认证标签，经 RFC 4648 无 padding Base32 与零宽字符（`U+200B`/`U+200C`）
 *   逐字符编码，包裹在 `\u2060\u2060\u200D`…`\u200D\u2060\u2060` 定界符中追加到正文末尾。
 * - **模式 B（不可见溯源标记）**：[embedInvisibleToken] 将短校验位 `marker`（建议 10–16 bit / 2 字节）
 *   经 RFC 4648 无 padding Base32 与零宽字符编码，包裹在 `\u2060\u200D\u2060`…`\u200D\u200D\u2060`
 *   定界符中追加到正文末尾，不改变可见文本。
 *
 * ## 诚实声明（局限性）
 * 本编码器基于零宽 Unicode 隐写，**不承诺抗主动裁剪**：接收方或中间平台只要剥离零宽字符
 * （例如调用 [strip] 或过滤 `[\p{Cf}]`），即可彻底移除水印。此外，模式 A 仅做完整性认证，
 * 不对载荷本身加密；如需机密性需在上层额外加密。
 */
object TextWatermarkEncoder {
    /**
     * 在 [plainText] 末尾嵌入模式 A 可逆隐藏水印载荷（允许 [plainText] 为空串）。
     *
     * 帧格式：`mw/1` + `|` + `payloadLen(uint8)` + `payloadBytes(UTF-8 JSON)` + `tag(16B)`。
     * 其中 `tag = HMAC-SHA256(key, payloadBytes)` 取前 16 字节。
     *
     * @throws IllegalArgumentException 当载荷字段非法、密钥为空，或序列化后的 UTF-8 JSON
     *   超过 [TextWatermarkFormat.MAX_PAYLOAD_BYTES]（128 字节）时抛出。
     */
    fun embedReversible(
        plainText: String,
        payload: ReversiblePayload,
        key: ByteArray,
    ): String {
        require(payload.senderId.isNotBlank()) { "senderId must not be blank" }
        require(payload.keyId.isNotBlank()) { "keyId must not be blank" }
        require(payload.timestampMs >= 0L) { "timestampMs must be non-negative" }
        require(key.isNotEmpty()) { "HMAC key must not be empty" }

        val payloadJson = watermarkJson.encodeToString(ReversiblePayload.serializer(), payload)
        val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
        require(payloadBytes.size in 1..TextWatermarkFormat.MAX_PAYLOAD_BYTES) {
            "Watermark payload exceeds maximum size: ${payloadBytes.size} > ${TextWatermarkFormat.MAX_PAYLOAD_BYTES} bytes"
        }

        val tag = computeHmacSha256(key, payloadBytes).copyOf(TextWatermarkFormat.TAG_LENGTH_BYTES)

        val frame = ByteArray(
            TextWatermarkFormat.HEADER_BYTES_SIZE + payloadBytes.size + TextWatermarkFormat.TAG_LENGTH_BYTES
        )
        var offset = 0
        TextWatermarkFormat.VERSION_BYTES.copyInto(frame, offset)
        offset += TextWatermarkFormat.VERSION_BYTES.size
        frame[offset++] = TextWatermarkFormat.FIELD_SEPARATOR_BYTE
        frame[offset++] = payloadBytes.size.toByte()
        payloadBytes.copyInto(frame, offset)
        offset += payloadBytes.size
        tag.copyInto(frame, offset)

        val base32 = Base32Codec.encode(frame)
        val encoded = ZeroWidthCodec.encodeFrame(
            base32 = base32,
            startSentinel = TextWatermarkFormat.REVERSIBLE_START,
            endSentinel = TextWatermarkFormat.REVERSIBLE_END,
        )
        return plainText + encoded
    }

    /**
     * 在 [plainText] 末尾嵌入模式 B 不可见溯源标记（允许 [plainText] 为空串）。
     *
     * @param marker 不可逆短标记，建议 10–16 bit（2 字节），允许范围 `1..32` 字节。
     * @throws IllegalArgumentException 当 [marker] 为空或超过 [TextWatermarkFormat.MAX_MARKER_BYTES] 时抛出。
     */
    fun embedInvisibleToken(
        plainText: String,
        marker: ByteArray,
    ): String {
        require(marker.isNotEmpty()) { "marker must not be empty" }
        require(marker.size <= TextWatermarkFormat.MAX_MARKER_BYTES) {
            "marker exceeds maximum size: ${marker.size} > ${TextWatermarkFormat.MAX_MARKER_BYTES} bytes"
        }

        val base32 = Base32Codec.encode(marker)
        val encoded = ZeroWidthCodec.encodeFrame(
            base32 = base32,
            startSentinel = TextWatermarkFormat.TOKEN_START,
            endSentinel = TextWatermarkFormat.TOKEN_END,
        )
        return plainText + encoded
    }

    /**
     * 从 `HMAC-SHA256(secret, "$messageId|$senderId")` 派生模式 B 的短溯源标记。
     * 默认截取前 [TextWatermarkFormat.DEFAULT_MARKER_BYTES]（2 字节 / 16 bit）。
     */
    fun deriveInvisibleMarker(
        secret: ByteArray,
        messageId: String,
        senderId: String,
        byteLength: Int = TextWatermarkFormat.DEFAULT_MARKER_BYTES,
    ): ByteArray {
        require(secret.isNotEmpty()) { "secret must not be empty" }
        require(messageId.isNotEmpty()) { "messageId must not be empty" }
        require(senderId.isNotEmpty()) { "senderId must not be empty" }
        require(byteLength in 1..TextWatermarkFormat.MAX_MARKER_BYTES) {
            "byteLength must be in 1..${TextWatermarkFormat.MAX_MARKER_BYTES}"
        }
        val input = "$messageId|$senderId".toByteArray(Charsets.UTF_8)
        return computeHmacSha256(secret, input).copyOf(byteLength)
    }

    /**
     * 移除文本中的所有零宽/不可见字符（参见 [TextWatermarkFormat.ZERO_WIDTH_CHARS]），
     * 用于「不携带水印的转发」与对照测试。
     */
    fun strip(text: String): String = TextWatermarkFormat.stripZeroWidth(text)
}
