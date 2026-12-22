package com.maodouchat.core.watermark

/**
 * 文本水印 HMAC 密钥的跨设备分发帧（协议版本 `kw/1`）。
 *
 * ## 关键安全前提（务必阅读）
 * **`kw/1` 帧本身不做 MAC / 签名**——若帧自身带 MAC，接收方在尚未持有密钥前无法验证，会陷入鸡生蛋问题。
 * 它的**认证完全来自传输层**：本帧只能嵌入在端到端加密（E2EE）消息正文中，只有持有会话密钥的
 * 发送方才能写入合法密文。因此：
 * 1. 接收侧**只允许在解密后的正文**里提取并接受 `kw/1` 帧；
 * 2. 若未来出现任何明文通道（或服务器可篡改的通道）复用该帧格式，**必须先补齐非对称签名**
 *    （如发送方身份密钥对 `kid || key` 签名）后再启用；
 * 3. 对端分发来的密钥仅用于接收侧**验签**，绝不得写入本机签发命名空间或用于签发出站水印。
 *
 * ## 帧格式与编码
 * 二进制布局：
 * `version ("kw/1", 4B ASCII) | separator ('|', 1B) | kidLen (uint8, 1B) | kid (1..32B ASCII) | key (32B)`
 *
 * 约束：
 * - `kid`：长度 `1..32`，字符集严格限定为 `[a-z0-9-]`；
 * - `key`：恰为 `32` 字节；
 * - 编码载体：复用 `mw/1` 的 RFC 4648 大写无 padding [Base32Codec] 与零宽位字符
 *   （`U+200B` = bit 0，`U+200C` = bit 1）；
 * - 定界符：起始 `\u2060\u2060\u2060`（3×WJ），结束 `\u200D\u200D\u200D`（3×ZWJ），
 *   与 [TextWatermarkFormat.REVERSIBLE_START]/[TextWatermarkFormat.REVERSIBLE_END] 及
 *   [TextWatermarkFormat.TOKEN_START]/[TextWatermarkFormat.TOKEN_END] 均不冲突；
 *   且按 `mw/1` 后追加 `kw/1` 的标准顺序拼接时，边界 `JWW + WWW = JWWWWW` 不产生任何伪定界符。
 *
 * ## 体积膨胀说明
 * - 最小帧（1B `kid`）：39B → 63 个 Base32 字符 → 315 位字符 + 6 定界符 = 321 UTF-16 码元（约 963B UTF-8）；
 * - 典型帧（11B `w1-<8hex>`）：49B → 79 个 Base32 字符 → 395 位字符 + 6 定界符 = 401 UTF-16 码元（约 1.2KB UTF-8）；
 * - 最大帧（32B `kid`）：70B → 112 个 Base32 字符 → 560 位字符 + 6 定界符 = 566 UTF-16 码元（约 1.7KB UTF-8）。
 * 发送侧应按 `(chatId, kid)` 仅首次携带，避免后续消息重复膨胀。
 *
 * ## 已知局限
 * - 本协议仅分发密钥材料，不提供前向保密密钥轮换或密钥撤销语义；
 * - 在群聊中，`kw/1` 嵌于群 E2EE 正文，因此该会话密钥对所有群成员可见；
 * - 零宽载体不承诺抗主动裁剪（若中间环节剥离零宽字符，帧会丢失）。
 */
object TextWatermarkKeyDistribution {
    /** 密钥分发帧协议版本号。 */
    const val VERSION: String = "kw/1"

    /** 版本号 ASCII 字节（4 字节）。 */
    val VERSION_BYTES: ByteArray = VERSION.toByteArray(Charsets.US_ASCII)

    /** 密钥分发帧起始定界符（3 × U+2060 WORD JOINER），与 `mw/1` 定界符不冲突。 */
    const val START_SENTINEL: String = "\u2060\u2060\u2060"

    /** 密钥分发帧结束定界符（3 × U+200D ZERO WIDTH JOINER），与 `mw/1` 定界符不冲突。 */
    const val END_SENTINEL: String = "\u200D\u200D\u200D"

    /** 固定头部字节数：`version(4) + separator(1) + kidLen(1) = 6`。 */
    const val HEADER_BYTES_SIZE: Int = 4 + 1 + 1

    /** `kid` 允许的最小长度。 */
    const val MIN_KID_LENGTH: Int = 1

    /** `kid` 允许的最大长度。 */
    const val MAX_KID_LENGTH: Int = 32

    /** `key` 必须精确等于 32 字节。 */
    const val KEY_BYTES: Int = 32

    /** 最小合法二进制帧字节数：`6 + 1 + 32 = 39`。 */
    const val MIN_FRAME_BYTES: Int = HEADER_BYTES_SIZE + MIN_KID_LENGTH + KEY_BYTES

    /** 最大合法二进制帧字节数：`6 + 32 + 32 = 70`。 */
    const val MAX_FRAME_BYTES: Int = HEADER_BYTES_SIZE + MAX_KID_LENGTH + KEY_BYTES

    /** 最小合法零宽位数据字符数。 */
    val MIN_ZWC_BITS: Int =
        Base32Codec.encodedLength(MIN_FRAME_BYTES) * TextWatermarkFormat.BITS_PER_BASE32_CHAR

    /** 最大合法零宽位数据字符数。 */
    val MAX_ZWC_BITS: Int =
        Base32Codec.encodedLength(MAX_FRAME_BYTES) * TextWatermarkFormat.BITS_PER_BASE32_CHAR

    private val MIN_ENCODED_FRAME_LEN: Int =
        START_SENTINEL.length + MIN_ZWC_BITS + END_SENTINEL.length

    /**
     * 已通过格式校验的 `kw/1` 密钥分发载荷。
     * [toString] 不输出原始密钥字节，避免意外泄漏到日志。
     */
    data class Distribution(
        val kid: String,
        val key: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Distribution) return false
            return kid == other.kid && key.contentEquals(other.key)
        }

        override fun hashCode(): Int = 31 * kid.hashCode() + key.contentHashCode()

        override fun toString(): String = "Distribution(kid=$kid, key=<${key.size}B>)"
    }

    /** 校验 `kid` 是否严格满足长度 `1..32` 且仅含 `[a-z0-9-]`。 */
    fun isValidKeyId(kid: String): Boolean {
        if (kid.length !in MIN_KID_LENGTH..MAX_KID_LENGTH) return false
        for (ch in kid) {
            if (!isValidKeyIdChar(ch.code)) return false
        }
        return true
    }

    /**
     * 将 `(kid, key)` 编码为独立的 `kw/1` 零宽帧。
     * `kid` 非法或 `key.size != 32` 时返回 `null`，不抛异常。
     */
    fun encode(kid: String, key: ByteArray): String? {
        if (!isValidKeyId(kid) || key.size != KEY_BYTES) return null
        val kidBytes = kid.toByteArray(Charsets.US_ASCII)
        val frame = ByteArray(HEADER_BYTES_SIZE + kidBytes.size + KEY_BYTES)
        var offset = 0
        VERSION_BYTES.copyInto(frame, offset)
        offset += VERSION_BYTES.size
        frame[offset++] = TextWatermarkFormat.FIELD_SEPARATOR_BYTE
        frame[offset++] = kidBytes.size.toByte()
        kidBytes.copyInto(frame, offset)
        offset += kidBytes.size
        key.copyInto(frame, offset)

        val base32 = Base32Codec.encode(frame)
        return ZeroWidthCodec.encodeFrame(
            base32 = base32,
            startSentinel = START_SENTINEL,
            endSentinel = END_SENTINEL,
        )
    }

    /**
     * 从 **已解密** 的 [text] 中提取第一个合法 `kw/1` 密钥分发帧。
     * 多帧共存时返回第一个合法帧；畸形、非法字符、长度越界、定界符未配对或截断均返回 `null`，不抛异常。
     */
    fun extract(text: String): Distribution? {
        if (text.length < MIN_ENCODED_FRAME_LEN) return null
        return try {
            var searchFrom = 0
            while (searchFrom <= text.length - MIN_ENCODED_FRAME_LEN) {
                val startIdx = text.indexOf(START_SENTINEL, searchFrom)
                if (startIdx < 0) return null
                val dataStart = startIdx + START_SENTINEL.length
                val limit = minOf(text.length, dataStart + MAX_ZWC_BITS)
                var pos = dataStart
                while (pos < limit) {
                    val ch = text[pos]
                    if (ch != TextWatermarkFormat.ZW_BIT_ZERO && ch != TextWatermarkFormat.ZW_BIT_ONE) break
                    pos++
                }
                val bitLen = pos - dataStart
                if (bitLen in MIN_ZWC_BITS..MAX_ZWC_BITS &&
                    bitLen % TextWatermarkFormat.BITS_PER_BASE32_CHAR == 0 &&
                    text.startsWith(END_SENTINEL, pos)
                ) {
                    val decoded = decodeFrame(text, dataStart, bitLen)
                    if (decoded != null) return decoded
                    searchFrom = pos + END_SENTINEL.length
                } else {
                    searchFrom = startIdx + 1
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 移除 [text] 中所有由 [START_SENTINEL]…[END_SENTINEL] 包裹且数据段严格由零宽位字符
     * 组成的 `kw/1` 帧，保留其余正文内容与 `mw/1` / 模式 B 帧不动，不误删普通字符或孤立定界符后的正文。
     */
    fun strip(text: String): String {
        if (text.isEmpty() || text.indexOf(START_SENTINEL) < 0) return text
        val sb = StringBuilder(text.length)
        var cursor = 0
        while (cursor < text.length) {
            val startIdx = text.indexOf(START_SENTINEL, cursor)
            if (startIdx < 0) {
                sb.append(text, cursor, text.length)
                break
            }
            sb.append(text, cursor, startIdx)
            val dataStart = startIdx + START_SENTINEL.length
            val limit = minOf(text.length, dataStart + MAX_ZWC_BITS)
            var pos = dataStart
            while (pos < limit) {
                val ch = text[pos]
                if (ch != TextWatermarkFormat.ZW_BIT_ZERO && ch != TextWatermarkFormat.ZW_BIT_ONE) break
                pos++
            }
            val bitLen = pos - dataStart
            if (bitLen in 1..MAX_ZWC_BITS && text.startsWith(END_SENTINEL, pos)) {
                cursor = pos + END_SENTINEL.length
            } else {
                sb.append(text[startIdx])
                cursor = startIdx + 1
            }
        }
        return sb.toString()
    }

    private fun decodeFrame(text: String, dataStart: Int, bitLen: Int): Distribution? {
        val alphabet = TextWatermarkFormat.BASE32_ALPHABET
        val charCount = bitLen / TextWatermarkFormat.BITS_PER_BASE32_CHAR
        val b32 = StringBuilder(charCount)
        var pos = dataStart
        repeat(charCount) {
            var value = 0
            repeat(TextWatermarkFormat.BITS_PER_BASE32_CHAR) {
                val bit = when (text[pos++]) {
                    TextWatermarkFormat.ZW_BIT_ZERO -> 0
                    TextWatermarkFormat.ZW_BIT_ONE -> 1
                    else -> return null
                }
                value = (value shl 1) or bit
            }
            b32.append(alphabet[value])
        }

        val frame = Base32Codec.decode(b32.toString()) ?: return null
        if (frame.size !in MIN_FRAME_BYTES..MAX_FRAME_BYTES) return null

        for (i in VERSION_BYTES.indices) {
            if (frame[i] != VERSION_BYTES[i]) return null
        }
        if (frame[VERSION_BYTES.size] != TextWatermarkFormat.FIELD_SEPARATOR_BYTE) return null

        val kidLen = frame[VERSION_BYTES.size + 1].toInt() and 0xFF
        if (kidLen !in MIN_KID_LENGTH..MAX_KID_LENGTH) return null
        if (frame.size != HEADER_BYTES_SIZE + kidLen + KEY_BYTES) return null

        val kidEnd = HEADER_BYTES_SIZE + kidLen
        for (i in HEADER_BYTES_SIZE until kidEnd) {
            if (!isValidKeyIdChar(frame[i].toInt() and 0xFF)) return null
        }
        val kid = String(frame, HEADER_BYTES_SIZE, kidLen, Charsets.US_ASCII)
        val key = frame.copyOfRange(kidEnd, frame.size)
        return Distribution(kid = kid, key = key)
    }

    private fun isValidKeyIdChar(code: Int): Boolean =
        code in 'a'.code..'z'.code || code in '0'.code..'9'.code || code == '-'.code
}
