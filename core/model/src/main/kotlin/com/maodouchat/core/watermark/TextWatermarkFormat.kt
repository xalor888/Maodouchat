package com.maodouchat.core.watermark

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 可逆文本水印（模式 A）携带的结构化载荷。
 *
 * 序列化后的紧凑 JSON 形如：
 * `{"id":"<senderId>","ts":<epochMs>,"kid":"<keyId>"}`
 *
 * 注意：该载荷**只做认证（HMAC-SHA256），不做加密**。任何提取零宽字符并做 Base32 解码的
 * 一方都能读取这些字段；若未来需要机密性，必须在协议上层对 `payloadBytes` 单独加密。
 */
@Serializable
data class ReversiblePayload(
    @SerialName("id")
    val senderId: String,
    @SerialName("ts")
    val timestampMs: Long,
    @SerialName("kid")
    val keyId: String,
)

/**
 * 消息级「想曰」纯文本水印协议（`mw/1`）的格式常量、载体定义与基础编解码原语。
 *
 * ## 协议概览
 * 本包是**纯 Kotlin 编解码原型库**，不接 HTTP/WS 路由，也不修改 Android 端；
 * 与 `com.maodouchat.server.watermark` 下的图片盲水印（DWT/SVD）并列共存、互不依赖。
 *
 * ## 编码与载体
 * - **Base32 变体**：RFC 4648 大写字母表（`A–Z`, `2–7`），**无 padding（`=`）**。
 *   解码时严格拒绝非法字符、小写字母、`=`、非法长度（`len % 8` 不属于 `{0,2,4,5,7}`）
 *   以及尾部未归零的填充位。
 * - **零宽字符映射（逐 Base32 字符 5 bit，MSB 在前）**：
 *   - bit `0` → `U+200B`（ZERO WIDTH SPACE, ZWSP）
 *   - bit `1` → `U+200C`（ZERO WIDTH NON-JOINER, ZWNJ）
 * - **帧定界符（仅由 `U+2060` 与 `U+200D` 组成，与数据位字母表完全不相交）**：
 *   - 模式 A（可逆载荷）：起始 `\u2060\u2060\u200D`，结束 `\u200D\u2060\u2060`
 *   - 模式 B（不可见溯源标记）：起始 `\u2060\u200D\u2060`，结束 `\u200D\u200D\u2060`
 *   - 密钥分发帧（`kw/1`，见 [TextWatermarkKeyDistribution]）：起始 `\u2060\u2060\u2060`，结束 `\u200D\u200D\u200D`
 *   各套定界符互不重叠、互不为子串，因此同一文本可同时携带模式 A、模式 B 水印与 `kw/1` 帧。
 *
 * ## 帧二进制格式
 * - **模式 A（Reversible）**：
 *   `version ("mw/1", 4B) | separator ('|', 1B) | payloadLen (uint8, 1B) | payloadBytes (1..128B UTF-8 JSON) | tag (16B)`
 *   其中 `tag = HMAC-SHA256(key, payloadBytes)` 的前 16 字节（128 bit）。
 * - **模式 B（Invisible Provenance Token）**：
 *   直接对 `marker`（建议 10–16 bit / 2 字节，允许 1..32 字节）做 Base32 + 零宽编码后追加到正文末尾。
 *
 * ## 已知局限与诚实声明
 * 1. **不承诺抗主动裁剪**：零宽隐写对主动清洗/删除非常脆弱。任何去除零宽字符的转发、编辑器规范化、
 *    正则过滤（如 `[\p{Cf}]`）或人工重打都能彻底消除水印。这是零宽 steganography 的固有性质。
 * 2. **模式 A 不提供机密性**：载荷明文可见（Base32 + 零宽仅为隐藏呈现，不是加密）。
 * 3. **模式 B 存在随机碰撞**：N bit 校验位的误报概率约为 `2^-N`（16 bit ≈ 1/65,536；10 bit ≈ 1/1,024），
 *    仅作为轻量归属指示，不可替代密码学签名。
 * 4. **体积膨胀**：每 1 个 Base32 字符占 5 个零宽 UTF-16 码元（15 字节 UTF-8），
 *    128 字节最大载荷对应 150 字节帧 → 240 个 Base32 字符 → 1,206 个零宽字符（约 3.6 KB UTF-8）。
 *    接入消息链路时需关注消息长度限制。
 * 5. **ZWJ emoji 副作用**：[stripZeroWidth] 会移除所有登记的零宽/不可见字符（包含 `U+200D` ZWJ），
 *    因此也会拆分包含 ZWJ 的复合 emoji（如家庭 emoji）。
 * 6. **HMAC 覆盖范围**：`mw/1` 中 `tag` 按规范仅对 `payloadBytes` 计算；`version` 与 `payloadLen`
 *    由解码器在结构层严格校验。后续协议版本可考虑将头部一并纳入 MAC 输入。
 */
object TextWatermarkFormat {
    /** 协议版本号字符串。 */
    const val VERSION: String = "mw/1"

    /** 版本号 ASCII 字节（4 字节）。 */
    val VERSION_BYTES: ByteArray = VERSION.toByteArray(Charsets.US_ASCII)

    /** 帧头部与载荷长度字段之间的分隔符。 */
    const val FIELD_SEPARATOR: Char = '|'
    val FIELD_SEPARATOR_BYTE: Byte = FIELD_SEPARATOR.code.toByte()

    /** 模式 A 的 UTF-8 JSON 载荷最大字节数（128 字节，可由 uint8 无歧义表示）。 */
    const val MAX_PAYLOAD_BYTES: Int = 128

    /** 模式 A 的 HMAC-SHA256 截断认证标签长度（16 字节 / 128 bit）。 */
    const val TAG_LENGTH_BYTES: Int = 16

    /** 认证标签使用的 HMAC 算法名。 */
    const val HMAC_ALGORITHM: String = "HmacSHA256"

    /** 模式 A 固定头部字节数：`version(4) + separator(1) + payloadLen(1) = 6`。 */
    const val HEADER_BYTES_SIZE: Int = 4 + 1 + 1

    /** 模式 A 最大帧字节数：`6 + 128 + 16 = 150`。 */
    const val MAX_REVERSIBLE_FRAME_BYTES: Int = HEADER_BYTES_SIZE + MAX_PAYLOAD_BYTES + TAG_LENGTH_BYTES

    /** 模式 B 默认推荐 marker 长度（2 字节 = 16 bit）。 */
    const val DEFAULT_MARKER_BYTES: Int = 2

    /** 模式 B 允许的 marker 最大长度（32 字节 = 256 bit）。 */
    const val MAX_MARKER_BYTES: Int = 32

    /** 数据位 `0` 的零宽载体字符：U+200B ZERO WIDTH SPACE。 */
    const val ZW_BIT_ZERO: Char = '\u200B'

    /** 数据位 `1` 的零宽载体字符：U+200C ZERO WIDTH NON-JOINER。 */
    const val ZW_BIT_ONE: Char = '\u200C'

    /** 定界符组件字符：U+200D ZERO WIDTH JOINER。 */
    const val ZW_JOINER: Char = '\u200D'

    /** 定界符组件字符：U+2060 WORD JOINER。 */
    const val ZW_WORD_JOINER: Char = '\u2060'

    /** 模式 A（可逆载荷）起始定界符。 */
    const val REVERSIBLE_START: String = "\u2060\u2060\u200D"

    /** 模式 A（可逆载荷）结束定界符。 */
    const val REVERSIBLE_END: String = "\u200D\u2060\u2060"

    /** 模式 B（不可见溯源标记）起始定界符。 */
    const val TOKEN_START: String = "\u2060\u200D\u2060"

    /** 模式 B（不可见溯源标记）结束定界符。 */
    const val TOKEN_END: String = "\u200D\u200D\u2060"

    /** 每个 Base32 字符占用的零宽位字符数量。 */
    const val BITS_PER_BASE32_CHAR: Int = 5

    /** Base32 字符表（RFC 4648，大写无 padding）。 */
    const val BASE32_ALPHABET: String = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /**
     * [stripZeroWidth] 会移除的全部零宽与不可见格式控制字符集合：
     * - `U+200B` ZWSP（数据位 0）
     * - `U+200C` ZWNJ（数据位 1）
     * - `U+200D` ZWJ（定界符）
     * - `U+200E` LRM / `U+200F` RLM
     * - `U+2060` WJ（定界符）
     * - `U+2061`–`U+2064` 不可见数学运算符
     * - `U+FEFF` ZWNBSP / BOM
     */
    val ZERO_WIDTH_CHARS: Set<Char> = setOf(
        '\u200B',
        '\u200C',
        '\u200D',
        '\u200E',
        '\u200F',
        '\u2060',
        '\u2061',
        '\u2062',
        '\u2063',
        '\u2064',
        '\uFEFF',
    )

    /** 解码端接受的模式 A 最大零宽数据字符数（按 150B 帧上限留足精确界）。 */
    val MAX_REVERSIBLE_ZWC_BITS: Int =
        Base32Codec.encodedLength(MAX_REVERSIBLE_FRAME_BYTES) * BITS_PER_BASE32_CHAR

    /** 解码端接受的模式 B 最大零宽数据字符数（按 32B marker 上限留足精确界）。 */
    val MAX_TOKEN_ZWC_BITS: Int =
        Base32Codec.encodedLength(MAX_MARKER_BYTES) * BITS_PER_BASE32_CHAR

    /**
     * 移除文本中的所有零宽/不可见格式控制字符（参见 [ZERO_WIDTH_CHARS]）。
     * 用于「不携带水印的转发」与对照测试。
     */
    fun stripZeroWidth(text: String): String {
        if (text.isEmpty()) return text
        var firstInvisible = -1
        for (i in text.indices) {
            if (text[i] in ZERO_WIDTH_CHARS) {
                firstInvisible = i
                break
            }
        }
        if (firstInvisible == -1) return text
        val sb = StringBuilder(text.length - 1)
        sb.append(text, 0, firstInvisible)
        for (i in firstInvisible + 1 until text.length) {
            val ch = text[i]
            if (ch !in ZERO_WIDTH_CHARS) sb.append(ch)
        }
        return sb.toString()
    }
}

val watermarkJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = false
    isLenient = false
}

fun computeHmacSha256(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance(TextWatermarkFormat.HMAC_ALGORITHM)
    mac.init(SecretKeySpec(key, TextWatermarkFormat.HMAC_ALGORITHM))
    return mac.doFinal(data)
}

/**
 * 严格的 RFC 4648 Base32（大写、无 padding `=`）编解码器。
 */
object Base32Codec {
    private val ALPHABET = TextWatermarkFormat.BASE32_ALPHABET.toCharArray()
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) {
            this[ALPHABET[i].code] = i
        }
    }

    fun encodedLength(byteCount: Int): Int {
        if (byteCount <= 0) return 0
        return (byteCount * 8 + 4) / 5
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder(encodedLength(data.size))
        var buffer = 0
        var bitsLeft = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            sb.append(ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return sb.toString()
    }

    /**
     * 解码 RFC 4648 大写无 padding Base32 字符串。
     * 遇到非法字符、小写、`=`、非法长度或非零尾部填充位时返回 `null`。
     */
    fun decode(input: String): ByteArray? {
        if (input.isEmpty()) return null
        val rem = input.length % 8
        if (rem != 0 && rem != 2 && rem != 4 && rem != 5 && rem != 7) return null

        val out = ByteArray((input.length * 5) / 8)
        var outIdx = 0
        var buffer = 0
        var bitsLeft = 0
        for (ch in input) {
            val code = ch.code
            if (code >= DECODE_TABLE.size) return null
            val value = DECODE_TABLE[code]
            if (value == -1) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out[outIdx++] = ((buffer shr bitsLeft) and 0xFF).toByte()
            }
        }
        if (bitsLeft >= 5) return null
        if (bitsLeft > 0) {
            val mask = (1 shl bitsLeft) - 1
            if ((buffer and mask) != 0) return null
        }
        return if (outIdx == out.size) out else null
    }
}

/**
 * 在 Base32 字符串与零宽字符帧之间转换。
 */
object ZeroWidthCodec {
    private val ALPHABET = TextWatermarkFormat.BASE32_ALPHABET

    fun encodeFrame(base32: String, startSentinel: String, endSentinel: String): String {
        val sb = StringBuilder(
            startSentinel.length + base32.length * TextWatermarkFormat.BITS_PER_BASE32_CHAR + endSentinel.length
        )
        sb.append(startSentinel)
        for (ch in base32) {
            val idx = ALPHABET.indexOf(ch)
            require(idx >= 0) { "Illegal Base32 character: $ch" }
            for (bit in 4 downTo 0) {
                sb.append(
                    if (((idx shr bit) and 1) == 1) {
                        TextWatermarkFormat.ZW_BIT_ONE
                    } else {
                        TextWatermarkFormat.ZW_BIT_ZERO
                    }
                )
            }
        }
        sb.append(endSentinel)
        return sb.toString()
    }

    /**
     * 提取文本中最后一个 `startSentinel ... endSentinel` 零宽帧并还原为 Base32 字符串。
     * 若定界符缺失、包含非位字符、长度非 5 的倍数或超过 [maxBits]，返回 `null`。
     */
    fun extractLastFrame(
        text: String,
        startSentinel: String,
        endSentinel: String,
        maxBits: Int,
    ): String? {
        val endIdx = text.lastIndexOf(endSentinel)
        if (endIdx < startSentinel.length) return null
        val startIdx = text.lastIndexOf(startSentinel, endIdx - 1)
        if (startIdx < 0) return null

        val dataStart = startIdx + startSentinel.length
        val bitLen = endIdx - dataStart
        if (bitLen <= 0 || bitLen > maxBits || bitLen % TextWatermarkFormat.BITS_PER_BASE32_CHAR != 0) {
            return null
        }

        val charCount = bitLen / TextWatermarkFormat.BITS_PER_BASE32_CHAR
        val sb = StringBuilder(charCount)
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
            sb.append(ALPHABET[value])
        }
        return sb.toString()
    }
}
