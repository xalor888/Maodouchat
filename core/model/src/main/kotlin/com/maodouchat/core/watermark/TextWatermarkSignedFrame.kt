package com.maodouchat.core.watermark

/**
 * 文本水印的**签名附带帧** `sw/1`（B5 第二步）。
 *
 * ## 作用
 *
 * `mw/1` 的完整性来自 HMAC，而 HMAC 用的对称密钥会经 `kw/1` 分发（群聊里全员可见），
 * 因此群内成员可以伪造出「能通过 HMAC 校验」的水印。`sw/1` 承载发送方对这一帧的
 * **ECDSA P-256 分离签名**（见 [WatermarkSignature]），接收方用公钥验签即可判断
 * 「这确实是我认识的那个发送方签的」，群成员只能验、不能造。
 *
 * ## 帧格式（二进制）
 *
 * ```text
 * version("sw/1", 4B) | separator('|', 1B) | kidLen(1B) | kid(kidLen, [a-z0-9-])
 *   | flags(1B: bit0 = 1 表示本帧携带公钥)
 *   | [pubKeyLen(2B, 大端) | pubKey(pubKeyLen) ]   // 仅当 flags.bit0 = 1
 *   | sigLen(2B, 大端) | sig(sigLen)
 * ```
 *
 * - `kid`：1..32 字符，与 `mw/1`/`kw/1` 的 keyId 同规则；
 * - `pubKey`：X.509 SPKI DER，1..[WatermarkSignature.MAX_PUBLIC_KEY_BYTES] 字节；
 * - `sig`：DER 签名，[WatermarkSignature.MIN_SIGNATURE_BYTES]..[WatermarkSignature.MAX_SIGNATURE_BYTES] 字节。
 *
 * ## 为什么要一个「可选带公钥」的标志位
 *
 * 公钥约 91 字节、转成零宽后体积可观。**首次**向某个会话下发时把公钥一起带上（自包含、无需
 * 额外通道），之后只发签名（收方已有 `kid → 公钥` 的本地记录）。这避免了每条消息都重复 91 字节。
 *
 * ## 定界符
 *
 * 起始 `U+2061 U+200D U+200D`、结束 `U+200D U+200D U+2061`。
 *
 * 注意：仅用 `U+2060`(W) 与 `U+200D`(J) 的三字符组合**已被占满**——`mw/1` 用 `WWJ`/`JWW`、
 * 模式 B 用 `WJW`/`JJW`、`kw/1` 用 `WWW`/`JJJ`，且任何四字符组合都必然包含上面某个三字符
 * 组合（测试已锁定这一约束）。因此本帧引入 **`U+2061` FUNCTION APPLICATION** 作为区分字符，
 * 与该字符无关的旧帧不会与本帧互相误匹配。
 *
 * ## 诚实边界
 *
 * 本文件只提供**帧编解码与剥离**。发送侧「何时附带公钥/如何取私钥签名」与接收侧
 * 「验签通过才显示可信徽标」的接入尚未实现（见 `docs/rescue-roadmap.md` B5）。
 */
object TextWatermarkSignedFrame {

    /** 帧协议版本号。 */
    const val VERSION: String = "sw/1"

    val VERSION_BYTES: ByteArray = VERSION.toByteArray(Charsets.US_ASCII)

    /** 起始定界符：`WJJ`（U+2060 U+200D U+200D）。 */
    const val START_SENTINEL: String = "\u2061\u200D\u200D"

    /** 结束定界符：`JJW`（U+200D U+200D U+2060）。 */
    const val END_SENTINEL: String = "\u200D\u200D\u2061"

    /** flags 位：本帧携带公钥。 */
    const val FLAG_INCLUDES_PUBLIC_KEY: Int = 0x01

    const val MIN_KID_LENGTH: Int = 1
    const val MAX_KID_LENGTH: Int = 32

    /** 固定头部：version(4) + separator(1) + kidLen(1) + flags(1)。 */
    const val HEADER_BYTES_SIZE: Int = 4 + 1 + 1 + 1

    /** 最小帧：头部 + 1 字符 kid + sigLen(2) + 最小签名。 */
    const val MIN_FRAME_BYTES: Int =
        HEADER_BYTES_SIZE + MIN_KID_LENGTH + 2 + WatermarkSignature.MIN_SIGNATURE_BYTES

    /** 最大帧：头部 + 32 字符 kid + pubKeyLen(2) + 最大公钥 + sigLen(2) + 最大签名。 */
    const val MAX_FRAME_BYTES: Int =
        HEADER_BYTES_SIZE + MAX_KID_LENGTH + 2 + WatermarkSignature.MAX_PUBLIC_KEY_BYTES +
            2 + WatermarkSignature.MAX_SIGNATURE_BYTES

    private val MIN_ENCODED_FRAME_LEN: Int =
        START_SENTINEL.length + TextWatermarkFormat.BITS_PER_BASE32_CHAR * 8 + END_SENTINEL.length

    /** 已通过格式校验的 `sw/1` 载荷；[toString] 不打印密钥/签名内容。 */
    data class Signed(
        val kid: String,
        val signature: ByteArray,
        val publicKeyDer: ByteArray?,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Signed) return false
            return kid == other.kid &&
                signature.contentEquals(other.signature) &&
                when {
                    publicKeyDer == null && other.publicKeyDer == null -> true
                    publicKeyDer != null && other.publicKeyDer != null -> publicKeyDer.contentEquals(other.publicKeyDer)
                    else -> false
                }
        }

        override fun hashCode(): Int {
            var result = 31 * kid.hashCode() + signature.contentHashCode()
            result = 31 * result + (publicKeyDer?.contentHashCode() ?: 0)
            return result
        }

        override fun toString(): String =
            "Signed(kid=$kid, sig=<${signature.size}B>, publicKey=${publicKeyDer?.let { "<${it.size}B>" } ?: "absent"})"
    }

    /** `kid` 校验与 `kw/1` 同规则（1..32，`[a-z0-9-]`）。 */
    fun isValidKeyId(kid: String): Boolean = TextWatermarkKeyDistribution.isValidKeyId(kid)

    /**
     * 编码一个 `sw/1` 帧。任何非法输入返回 `null`（不抛异常）。
     *
     * @param publicKeyDer 传入非 null 时把公钥一并放进帧（`flags.bit0 = 1`）。
     */
    fun encode(kid: String, signature: ByteArray, publicKeyDer: ByteArray? = null): String? {
        if (!isValidKeyId(kid)) return null
        if (signature.size !in WatermarkSignature.MIN_SIGNATURE_BYTES..WatermarkSignature.MAX_SIGNATURE_BYTES) return null
        if (publicKeyDer != null) {
            if (publicKeyDer.isEmpty() || publicKeyDer.size > WatermarkSignature.MAX_PUBLIC_KEY_BYTES) return null
        }

        val kidBytes = kid.toByteArray(Charsets.US_ASCII)
        var size = HEADER_BYTES_SIZE + kidBytes.size + 2 + signature.size
        if (publicKeyDer != null) size += 2 + publicKeyDer.size

        val frame = ByteArray(size)
        var offset = 0
        VERSION_BYTES.copyInto(frame, offset); offset += VERSION_BYTES.size
        frame[offset++] = TextWatermarkFormat.FIELD_SEPARATOR_BYTE
        frame[offset++] = kidBytes.size.toByte()
        kidBytes.copyInto(frame, offset); offset += kidBytes.size
        frame[offset++] = if (publicKeyDer != null) FLAG_INCLUDES_PUBLIC_KEY.toByte() else 0
        if (publicKeyDer != null) {
            writeUInt16(frame, offset, publicKeyDer.size); offset += 2
            publicKeyDer.copyInto(frame, offset); offset += publicKeyDer.size
        }
        writeUInt16(frame, offset, signature.size); offset += 2
        signature.copyInto(frame, offset)

        val base32 = Base32Codec.encode(frame)
        return ZeroWidthCodec.encodeFrame(
            base32 = base32,
            startSentinel = START_SENTINEL,
            endSentinel = END_SENTINEL,
        )
    }

    /**
     * 从（已解密的）[text] 中提取第一个合法 `sw/1` 帧。
     *
     * 畸形、位字符不合法、长度越界、定界符未配对、末尾填充非法等一律返回 `null`，不抛异常。
     */
    fun extract(text: String): Signed? {
        if (text.length < MIN_ENCODED_FRAME_LEN) return null
        var searchFrom = 0
        while (true) {
            val startIdx = text.indexOf(START_SENTINEL, searchFrom)
            if (startIdx < 0) return null
            val dataStart = startIdx + START_SENTINEL.length
            var pos = dataStart
            val bits = StringBuilder()
            var terminated = false
            while (pos < text.length) {
                if (text.startsWith(END_SENTINEL, pos)) {
                    terminated = true
                    break
                }
                val ch = text[pos]
                when (ch) {
                    TextWatermarkFormat.ZW_BIT_ZERO -> bits.append('0')
                    TextWatermarkFormat.ZW_BIT_ONE -> bits.append('1')
                    else -> return null
                }
                pos++
            }
            if (terminated) {
                val parsed = decodeBits(bits.toString())
                if (parsed != null) return parsed
            }
            searchFrom = startIdx + 1
        }
    }

    /**
     * 移除所有 `sw/1` 帧，保留其余文本（含 `mw/1`、`kw/1`、模式 B 帧与普通字符）。
     */
    fun strip(text: String): String {
        if (text.indexOf(START_SENTINEL) < 0) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text.startsWith(START_SENTINEL, i)) {
                val endIdx = text.indexOf(END_SENTINEL, i + START_SENTINEL.length)
                if (endIdx >= 0) {
                    val candidate = text.substring(i, endIdx + END_SENTINEL.length)
                    // 复用 extract 的严格校验：只有**确实能解析成合法 sw/1 帧**才删除，
                    // 避免误删恰好被同类定界符包住的普通文本（也避免两套解析逻辑走偏）。
                    if (extract(candidate) != null) {
                        i = endIdx + END_SENTINEL.length
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }

    private fun maxZeroWidthBits(): Int =
        Base32Codec.encodedLength(MAX_FRAME_BYTES) * TextWatermarkFormat.BITS_PER_BASE32_CHAR

    private fun writeUInt16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 1] = (value and 0xFF).toByte()
    }

    private fun readUInt16(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 8) or (source[offset + 1].toInt() and 0xFF)

    private fun decodeBits(bits: String): Signed? {
        if (bits.isEmpty()) return null
        if (bits.length % TextWatermarkFormat.BITS_PER_BASE32_CHAR != 0) return null
        if (bits.length > maxZeroWidthBits()) return null
        val base32 = StringBuilder(bits.length / TextWatermarkFormat.BITS_PER_BASE32_CHAR)
        var index = 0
        while (index < bits.length) {
            var value = 0
            for (offset in 0 until TextWatermarkFormat.BITS_PER_BASE32_CHAR) {
                value = (value shl 1) or if (bits[index + offset] == '1') 1 else 0
            }
            base32.append(TextWatermarkFormat.BASE32_ALPHABET[value])
            index += TextWatermarkFormat.BITS_PER_BASE32_CHAR
        }
        val frame = Base32Codec.decode(base32.toString()) ?: return null
        return parseFrame(frame)
    }

    private fun parseFrame(frame: ByteArray): Signed? {
        if (frame.size < MIN_FRAME_BYTES || frame.size > MAX_FRAME_BYTES) return null
        if (frame.size < VERSION_BYTES.size + 1) return null
        for (i in VERSION_BYTES.indices) {
            if (frame[i] != VERSION_BYTES[i]) return null
        }
        var offset = VERSION_BYTES.size
        if (frame[offset] != TextWatermarkFormat.FIELD_SEPARATOR_BYTE) return null
        offset++
        if (offset >= frame.size) return null
        val kidLen = frame[offset].toInt() and 0xFF
        offset++
        if (kidLen !in MIN_KID_LENGTH..MAX_KID_LENGTH) return null
        if (offset + kidLen > frame.size) return null
        val kid = String(frame, offset, kidLen, Charsets.US_ASCII)
        if (!isValidKeyId(kid)) return null
        offset += kidLen

        if (offset >= frame.size) return null
        val flags = frame[offset].toInt() and 0xFF
        offset++
        if (flags and FLAG_INCLUDES_PUBLIC_KEY.inv() and 0xFF != 0) return null

        var publicKey: ByteArray? = null
        if (flags and FLAG_INCLUDES_PUBLIC_KEY != 0) {
            if (offset + 2 > frame.size) return null
            val keyLen = readUInt16(frame, offset); offset += 2
            if (keyLen == 0 || keyLen > WatermarkSignature.MAX_PUBLIC_KEY_BYTES) return null
            if (offset + keyLen > frame.size) return null
            publicKey = frame.copyOfRange(offset, offset + keyLen)
            offset += keyLen
        }

        if (offset + 2 > frame.size) return null
        val sigLen = readUInt16(frame, offset); offset += 2
        if (sigLen !in WatermarkSignature.MIN_SIGNATURE_BYTES..WatermarkSignature.MAX_SIGNATURE_BYTES) return null
        if (offset + sigLen != frame.size) return null
        val signature = frame.copyOfRange(offset, offset + sigLen)

        return Signed(kid = kid, signature = signature, publicKeyDer = publicKey)
    }
}
