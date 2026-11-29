package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// 消息 meta 拼加密附件引用的 fuzz 测试（清单 931 行 228 块）：
// toEncryptedAttachmentReference 此前零 FuzzTest 覆盖（编解码本身另有专测）。
// oracle 按生产代码手写：9 字段缺一即 null、逐字段校验边界、文件名消毒 + mime 小写。
class MessageAttachmentReferenceFuzzTest {

    private companion object {
        private const val MAX_PLAIN_BYTES = 100L * 1024L * 1024L
        private const val MAX_CIPHER_BYTES = MAX_PLAIN_BYTES + 64L
        private const val ID_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"
        private const val BASE64_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        private const val HEX_CHARSET = "0123456789abcdef"
        private const val FILENAME_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._- /:*?\"<>|\n\t中文"
        private val MIME_TYPES = listOf(
            "image/jpeg", "IMAGE/PNG", "Text/Plain", "audio/mpeg", "video/mp4",
            "application/octet-stream", "x-custom/type"
        )
    }

    private fun randomText(random: Random, alphabet: String, minLength: Int, maxLength: Int): String {
        val length = random.nextInt(minLength, maxLength + 1)
        return buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    private fun validMeta(
        attachmentId: String? = "att_" + "a".repeat(30),
        keyBase64: String? = "k".repeat(44),
        ivBase64: String? = "i".repeat(24),
        cipherSha256: String? = "c".repeat(64),
        plainSha256: String? = "e".repeat(64),
        cipherSize: Long? = 1_056L,
        fileName: String? = "photo.jpg",
        fileMimeType: String? = "image/jpeg",
        plainSize: Long? = 1_000L,
        durationMs: Long? = null,
    ) = MessageMeta(
        attachmentId = attachmentId,
        attachmentKeyBase64 = keyBase64,
        attachmentIvBase64 = ivBase64,
        attachmentCipherSha256 = cipherSha256,
        attachmentPlainSha256 = plainSha256,
        attachmentCipherSize = cipherSize,
        fileName = fileName,
        fileMimeType = fileMimeType,
        fileSizeBytes = plainSize,
        voiceDurationMs = durationMs,
    )

    private fun randomMeta(random: Random): MessageMeta {
        fun <T> pick(valid: () -> T, invalid: () -> T): T? {
            return when (random.nextInt(10)) {
                in 0..5 -> valid()
                6, 7 -> null
                else -> invalid()
            }
        }
        return validMeta(
            attachmentId = pick(
                { "att_" + randomText(random, ID_CHARSET, 20, 100) },
                {
                    when (random.nextInt(5)) {
                        0 -> "att_" + randomText(random, ID_CHARSET, 0, 19)
                        1 -> "att_" + randomText(random, ID_CHARSET, 101, 110)
                        2 -> "bad_" + randomText(random, ID_CHARSET, 20, 30)
                        3 -> "att_" + randomText(random, ID_CHARSET + "@# ", 20, 30)
                        else -> ""
                    }
                }
            ),
            keyBase64 = pick(
                { randomText(random, BASE64_CHARSET, 40, 48) },
                {
                    val len = random.nextInt(0, 60).let { if (it in 40..48) 39 else it }
                    randomText(random, BASE64_CHARSET, len, len)
                }
            ),
            ivBase64 = pick(
                { randomText(random, BASE64_CHARSET, 16, 24) },
                { randomText(random, BASE64_CHARSET, 0, 30) }
            ),
            cipherSha256 = pick(
                { randomText(random, HEX_CHARSET, 64, 64) },
                {
                    when (random.nextInt(4)) {
                        0 -> randomText(random, HEX_CHARSET, 0, 63)
                        1 -> randomText(random, HEX_CHARSET, 65, 70)
                        2 -> "C".repeat(64)
                        else -> "g".repeat(64)
                    }
                }
            ),
            plainSha256 = pick(
                { randomText(random, HEX_CHARSET, 64, 64) },
                {
                    when (random.nextInt(4)) {
                        0 -> randomText(random, HEX_CHARSET, 0, 63)
                        1 -> randomText(random, HEX_CHARSET, 65, 70)
                        2 -> "E".repeat(64)
                        else -> "z".repeat(64)
                    }
                }
            ),
            cipherSize = pick(
                { random.nextLong(17L, MAX_CIPHER_BYTES + 1L) },
                { listOf(0L, 16L, MAX_CIPHER_BYTES + 1L, -5L, 1L)[random.nextInt(5)] }
            ),
            fileName = pick(
                { randomText(random, FILENAME_ALPHABET, 1, 120) },
                {
                    when (random.nextInt(4)) {
                        0 -> "   "
                        1 -> randomText(random, FILENAME_ALPHABET, 121, 130)
                        2 -> "..."
                        else -> "///"
                    }
                }
            ),
            fileMimeType = pick(
                { MIME_TYPES[random.nextInt(MIME_TYPES.size)] },
                {
                    when (random.nextInt(3)) {
                        0 -> ""
                        1 -> "a".repeat(101)
                        else -> "   "
                    }
                }
            ),
            plainSize = pick(
                { random.nextLong(1L, MAX_PLAIN_BYTES + 1L) },
                { listOf(0L, MAX_PLAIN_BYTES + 1L, -1L)[random.nextInt(3)] }
            ),
            durationMs = when (random.nextInt(10)) {
                in 0..3 -> null
                in 4..7 -> random.nextLong(500L, 3_600_001L)
                else -> listOf(0L, 499L, 3_600_001L, -1L)[random.nextInt(4)]
            },
        )
    }

    // 生产 isValidAttachmentReference 的复刻：字段边界逐条照抄。
    private fun isValidRef228(ref: EncryptedAttachmentReference): Boolean {
        return ref.kind == "maodouchat-attachment-v1" &&
            ref.attachmentId.matches(Regex("^att_[A-Za-z0-9_-]{20,100}$")) &&
            ref.keyBase64.length in 40..48 &&
            ref.ivBase64.length in 16..24 &&
            ref.cipherSha256.matches(Regex("^[a-f0-9]{64}$")) &&
            ref.plainSha256.matches(Regex("^[a-f0-9]{64}$")) &&
            ref.cipherSize in 17L..MAX_CIPHER_BYTES &&
            ref.plainSize in 1L..MAX_PLAIN_BYTES &&
            (ref.durationMs == null || ref.durationMs in 500L..3_600_000L) &&
            ref.fileName.isNotBlank() && ref.fileName.length <= 120 &&
            ref.mimeType.isNotBlank() && ref.mimeType.length <= 100
    }

    // 生产 sanitizeFileName 的复刻：非法字符变 _、去首尾空白与点、截 120、空则 file。
    private fun sanitizedFileName228(value: String): String {
        return value
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
            .take(120)
            .ifBlank { "file" }
    }

    private fun expectedReference(meta: MessageMeta): EncryptedAttachmentReference? {
        val attachmentId = meta.attachmentId ?: return null
        val keyBase64 = meta.attachmentKeyBase64 ?: return null
        val ivBase64 = meta.attachmentIvBase64 ?: return null
        val cipherSha256 = meta.attachmentCipherSha256 ?: return null
        val plainSha256 = meta.attachmentPlainSha256 ?: return null
        val cipherSize = meta.attachmentCipherSize ?: return null
        val fileName = meta.fileName ?: return null
        val plainSize = meta.fileSizeBytes ?: return null
        val ref = EncryptedAttachmentReference(
            attachmentId = attachmentId,
            keyBase64 = keyBase64,
            ivBase64 = ivBase64,
            cipherSha256 = cipherSha256,
            plainSha256 = plainSha256,
            cipherSize = cipherSize,
            fileName = fileName,
            mimeType = meta.fileMimeType ?: "application/octet-stream",
            plainSize = plainSize,
            durationMs = meta.voiceDurationMs,
        )
        if (!isValidRef228(ref)) return null
        return ref.copy(
            fileName = sanitizedFileName228(ref.fileName),
            mimeType = ref.mimeType.lowercase().take(100),
        )
    }

    private fun messageWith(meta: MessageMeta, content: String = "hello"): Message =
        Message(id = "m1", chatId = "c1", senderId = "u1", content = content, meta = meta)

    @Test
    fun `random metas match oracle`() {
        val random = Random(0x2280A)
        repeat(300) { i ->
            val meta = randomMeta(random)
            assertEquals(
                expectedReference(meta),
                messageWith(meta).toEncryptedAttachmentReference(),
                "fuzz 迭代 #$i：meta=$meta"
            )
        }
    }

    @Test
    fun `boundary lengths flip result`() {
        val badMetas = listOf(
            "key 39 位" to validMeta(keyBase64 = "k".repeat(39)),
            "key 49 位" to validMeta(keyBase64 = "k".repeat(49)),
            "iv 15 位" to validMeta(ivBase64 = "i".repeat(15)),
            "iv 25 位" to validMeta(ivBase64 = "i".repeat(25)),
            "id 后缀 19 位" to validMeta(attachmentId = "att_" + "a".repeat(19)),
            "id 后缀 101 位" to validMeta(attachmentId = "att_" + "a".repeat(101)),
            "sha 大写" to validMeta(cipherSha256 = "C".repeat(64)),
            "sha 63 位" to validMeta(cipherSha256 = "c".repeat(63)),
            "cipherSize 16" to validMeta(cipherSize = 16L),
            "cipherSize 超上限" to validMeta(cipherSize = MAX_CIPHER_BYTES + 1L),
            "plainSize 0" to validMeta(plainSize = 0L),
            "plainSize 超上限" to validMeta(plainSize = MAX_PLAIN_BYTES + 1L),
            "duration 499" to validMeta(durationMs = 499L),
            "duration 3600001" to validMeta(durationMs = 3_600_001L),
            "mime 101 位" to validMeta(fileMimeType = "a".repeat(101)),
            "mime 全空白" to validMeta(fileMimeType = "   "),
            "文件名全空白" to validMeta(fileName = "   "),
            "文件名 121 位" to validMeta(fileName = "a".repeat(121)),
        )
        for ((label, meta) in badMetas) {
            assertNull(messageWith(meta).toEncryptedAttachmentReference(), "$label 必须回 null")
        }
        val goodMetas = listOf(
            "key 40 位" to validMeta(keyBase64 = "k".repeat(40)),
            "key 48 位" to validMeta(keyBase64 = "k".repeat(48)),
            "iv 16 位" to validMeta(ivBase64 = "i".repeat(16)),
            "iv 24 位" to validMeta(ivBase64 = "i".repeat(24)),
            "id 后缀 20 位" to validMeta(attachmentId = "att_" + "a".repeat(20)),
            "id 后缀 100 位" to validMeta(attachmentId = "att_" + "a".repeat(100)),
            "cipherSize 17" to validMeta(cipherSize = 17L),
            "cipherSize 上限" to validMeta(cipherSize = MAX_CIPHER_BYTES),
            "plainSize 1" to validMeta(plainSize = 1L),
            "plainSize 上限" to validMeta(plainSize = MAX_PLAIN_BYTES),
            "duration 500" to validMeta(durationMs = 500L),
            "duration 3600000" to validMeta(durationMs = 3_600_000L),
            "duration null" to validMeta(durationMs = null),
            "mime 100 位" to validMeta(fileMimeType = "a".repeat(100)),
        )
        for ((label, meta) in goodMetas) {
            val actual = messageWith(meta).toEncryptedAttachmentReference()
            assertEquals(expectedReference(meta), actual, "$label 必须出引用")
        }
        // 边界抖动：长度在边界 ±1 内翻转时，结果必须与 oracle 一致。
        val random = Random(0x2280B)
        repeat(200) { i ->
            val meta = when (random.nextInt(4)) {
                0 -> validMeta(keyBase64 = "k".repeat(random.nextInt(38, 51)))
                1 -> validMeta(ivBase64 = "i".repeat(random.nextInt(14, 27)))
                2 -> validMeta(attachmentId = "att_" + "a".repeat(random.nextInt(18, 103)))
                else -> validMeta(durationMs = random.nextLong(495L, 3_600_005L))
            }
            assertEquals(
                expectedReference(meta),
                messageWith(meta).toEncryptedAttachmentReference(),
                "边界抖动 #$i：meta=$meta"
            )
        }
    }

    @Test
    fun `pinned cases`() {
        val golden = validMeta(
            attachmentId = "att_" + "a".repeat(30),
            keyBase64 = "k".repeat(44),
            ivBase64 = "i".repeat(24),
            cipherSha256 = "c".repeat(64),
            plainSha256 = "e".repeat(64),
            cipherSize = 1_056L,
            fileName = "my photo.jpg",
            fileMimeType = "Image/JPEG",
            plainSize = 1_000L,
            durationMs = 1_500L,
        )
        assertEquals(
            EncryptedAttachmentReference(
                attachmentId = "att_" + "a".repeat(30),
                keyBase64 = "k".repeat(44),
                ivBase64 = "i".repeat(24),
                cipherSha256 = "c".repeat(64),
                plainSha256 = "e".repeat(64),
                cipherSize = 1_056L,
                fileName = "my photo.jpg",
                mimeType = "image/jpeg",
                plainSize = 1_000L,
                durationMs = 1_500L,
            ),
            messageWith(golden).toEncryptedAttachmentReference(),
            "黄金 meta 必须原样出引用（仅 mime 小写）"
        )
        // 9 个必填字段缺一即 null。
        val missing = listOf(
            "attachmentId" to validMeta(attachmentId = null),
            "keyBase64" to validMeta(keyBase64 = null),
            "ivBase64" to validMeta(ivBase64 = null),
            "cipherSha256" to validMeta(cipherSha256 = null),
            "plainSha256" to validMeta(plainSha256 = null),
            "cipherSize" to validMeta(cipherSize = null),
            "fileName" to validMeta(fileName = null),
            "plainSize" to validMeta(plainSize = null),
            "全部缺失" to MessageMeta(),
        )
        for ((label, meta) in missing) {
            assertNull(messageWith(meta).toEncryptedAttachmentReference(), "$label 缺失必须回 null")
        }
        // mime 缺省、文件名消毒：缺 mime 走默认值；全点文件名消毒为 file。
        val noMime = messageWith(validMeta(fileMimeType = null)).toEncryptedAttachmentReference()
        assertEquals("application/octet-stream", noMime?.mimeType, "mime 缺省必须是 application/octet-stream")
        val dots = messageWith(validMeta(fileName = "...")).toEncryptedAttachmentReference()
        assertEquals("file", dots?.fileName, "全点文件名必须消毒为 file")
        val slashes = messageWith(validMeta(fileName = "a/b:c.jpg")).toEncryptedAttachmentReference()
        assertEquals("a_b_c.jpg", slashes?.fileName, "非法字符必须变下划线")
    }

    @Test
    fun `content embedded meta path`() {
        val golden = validMeta()
        val embedded = "hello" + "<meta>" + MessageMetaJson.encodeMessageMeta(golden) + "</meta>"
        assertEquals(
            expectedReference(golden),
            messageWith(MessageMeta(), embedded).toEncryptedAttachmentReference(),
            "正文内嵌 meta 必须能拼出引用"
        )
        // 内嵌 JSON 损坏时回退到 meta 字段。
        val broken = "hello<meta>not json</meta>"
        assertEquals(
            expectedReference(golden),
            messageWith(golden, broken).toEncryptedAttachmentReference(),
            "内嵌损坏必须回退到 meta 字段"
        )
        assertNull(
            messageWith(MessageMeta(), broken).toEncryptedAttachmentReference(),
            "内嵌损坏且 meta 字段为空必须回 null"
        )
        // 内嵌 JSON 合法但无附件字段：解析出的空 meta 覆盖字段 meta。
        val emptyEmbedded = "hello" + "<meta>" + MessageMetaJson.encodeMessageMeta(MessageMeta()) + "</meta>"
        assertNull(
            messageWith(golden, emptyEmbedded).toEncryptedAttachmentReference(),
            "内嵌空 meta 必须覆盖字段 meta、回 null"
        )
        // 正文含字面 <meta> 时以最后一个为准。
        val literal = "a<meta>b" + "<meta>" + MessageMetaJson.encodeMessageMeta(golden) + "</meta>"
        assertEquals(
            expectedReference(golden),
            messageWith(MessageMeta(), literal).toEncryptedAttachmentReference(),
            "字面 <meta> 之后仍以最后一段为准"
        )
    }
}
