package com.maodouchat.domain.messaging

import com.maodouchat.core.crypto.EncryptedFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.io.TempDir

// fuzz 第二百二十七块：EncryptedAttachmentCrypto 的加解密往返。生产侧
// 是 AES-256-GCM + 双 SHA-256，测的是往返保真、篡改必败、尺寸门禁。

private fun sha256Hex227(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

class EncryptedAttachmentCryptoFuzzTest {
    @TempDir
    lateinit var tempDir: File

    private fun newFile(name: String) = File(tempDir, name).apply { createNewFile() }

    private fun newFolder(name: String) = File(tempDir, name).apply { mkdirs() }

    private fun EncryptedFile.reference() = EncryptedAttachmentReference(
        attachmentId = "att_227",
        keyBase64 = keyBase64,
        ivBase64 = ivBase64,
        cipherSha256 = cipherSha256,
        plainSha256 = plainSha256,
        cipherSize = cipherSize,
        fileName = "document.bin",
        mimeType = "application/octet-stream",
        plainSize = plainSize,
    )

    private fun assertCryptoFailure227(expected: AttachmentCryptoFailure, block: () -> Unit) {
        try {
            block()
            fail("Expected AttachmentCryptoException($expected)")
        } catch (error: AttachmentCryptoException) {
            assertEquals(expected, error.failure)
        }
    }

    @Test
    fun randomCases() {
        val r = Random(227301)
        val sizePool = listOf(1, 2, 3, 100, 1000, 8191, 8192, 8193, 16384, 16385, 65536)
        repeat(300) { i ->
            val size = if (r.nextBoolean()) sizePool.random(r) else r.nextInt(1, 70_001)
            val body = ByteArray(size) { r.nextInt(256).toByte() }
            val source = newFile("src-$i.bin").apply { writeBytes(body) }
            val progress = mutableListOf<Pair<Long, Long>>()
            val encrypted = EncryptedAttachmentCrypto.encryptFile(
                source,
                newFolder("up-$i"),
            ) { copied, total -> progress += copied to total }
            // GCM 密文 = 明文 + 16 字节认证标签。
            assertEquals(size.toLong(), encrypted.plainSize, "case=$i plainSize")
            assertEquals(size + 16L, encrypted.cipherSize, "case=$i cipherSize")
            assertEquals(32, Base64.getDecoder().decode(encrypted.keyBase64).size, "case=$i key bytes")
            assertEquals(12, Base64.getDecoder().decode(encrypted.ivBase64).size, "case=$i iv bytes")
            assertEquals(sha256Hex227(body), encrypted.plainSha256, "case=$i plain hash")
            assertEquals(
                sha256Hex227(encrypted.file.readBytes()),
                encrypted.cipherSha256,
                "case=$i cipher hash",
            )
            assertTrue(progress.isNotEmpty(), "case=$i progress reported")
            assertEquals(size.toLong(), progress.last().first, "case=$i progress ends at size")
            assertTrue(progress.zipWithNext().all { (a, b) -> a.first <= b.first }, "case=$i progress monotone")
            assertTrue(progress.all { it.second == size.toLong() }, "case=$i progress total is size")
            val target = newFile("dst-$i.bin")
            EncryptedAttachmentCrypto.decrypt(encrypted.file, target, encrypted.reference())
            assertContentEquals(body, target.readBytes(), "case=$i round trip bytes")
            assertTrue(
                EncryptedAttachmentCrypto.isValidCachedPlaintext(target, encrypted.reference()),
                "case=$i decrypted plaintext is valid cache",
            )
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(227302)
        // 跨 8192 缓冲边界的尺寸各来两遍；篡改位置随机落在首/中/尾字节。
        for (size in listOf(1, 8191, 8192, 8193, 16384, 65536)) {
            repeat(2) { round ->
                val body = ByteArray(size) { r.nextInt(256).toByte() }
                val source = newFile("b-$size-$round.bin").apply { writeBytes(body) }
                val encrypted = EncryptedAttachmentCrypto.encryptFile(source, newFolder("bup-$size-$round"))
                val target = newFile("bd-$size-$round.bin")
                EncryptedAttachmentCrypto.decrypt(encrypted.file, target, encrypted.reference())
                assertContentEquals(body, target.readBytes(), "size=$size round=$round")
                val offset = when (round) {
                    0 -> 0L
                    else -> r.nextLong(encrypted.cipherSize)
                }
                RandomAccessFile(encrypted.file, "rw").use { file ->
                    file.seek(offset)
                    val byte = file.read()
                    file.seek(offset)
                    file.write(byte.xor(0x01))
                }
                val tamperedTarget = newFile("bt-$size-$round.bin")
                assertCryptoFailure227(AttachmentCryptoFailure.INTEGRITY_FAILED) {
                    EncryptedAttachmentCrypto.decrypt(encrypted.file, tamperedTarget, encrypted.reference())
                }
                assertFalse(tamperedTarget.exists(), "size=$size tamper must delete target")
            }
        }
        // 空文件：copied <= 0 直接拒。
        val empty = newFile("empty.bin")
        assertCryptoFailure227(AttachmentCryptoFailure.SIZE_MISMATCH) {
            EncryptedAttachmentCrypto.encryptFile(empty, newFolder("empty-up"))
        }
        // 声明尺寸与实际不符、负尺寸、打不开输入、超大声明，各走各的失败码。
        val five = "12345".toByteArray()
        assertCryptoFailure227(AttachmentCryptoFailure.SIZE_MISMATCH) {
            EncryptedAttachmentCrypto.encryptToTarget(
                newFile("mismatch.bin"), 10L, { ByteArrayInputStream(five) },
            ) { _, _ -> }
        }
        assertCryptoFailure227(AttachmentCryptoFailure.SIZE_MISMATCH) {
            EncryptedAttachmentCrypto.encryptToTarget(
                newFile("negative.bin"), -1L, { ByteArrayInputStream(five) },
            ) { _, _ -> }
        }
        assertCryptoFailure227(AttachmentCryptoFailure.READ_FAILED) {
            EncryptedAttachmentCrypto.encryptToTarget(
                newFile("null-input.bin"), 5L, { null },
            ) { _, _ -> }
        }
        assertCryptoFailure227(AttachmentCryptoFailure.TOO_LARGE) {
            EncryptedAttachmentCrypto.encryptToTarget(
                newFile("too-large.bin"), MAX_ATTACHMENT_PLAIN_BYTES + 1, { ByteArrayInputStream(five) },
            ) { _, _ -> }
        }
    }

    @Test
    fun pinnedCases() {
        // 1 字节也能往返；密文恰好 17 字节（1 + 16 标签）。
        val one = newFile("one.bin").apply { writeBytes(byteArrayOf(0x42)) }
        val encrypted = EncryptedAttachmentCrypto.encryptFile(one, newFolder("one-up"))
        assertEquals(17L, encrypted.cipherSize, "1-byte cipher is 17 bytes")
        val target = newFile("one-out.bin")
        EncryptedAttachmentCrypto.decrypt(encrypted.file, target, encrypted.reference())
        assertContentEquals(byteArrayOf(0x42), target.readBytes(), "1-byte round trip")
        // 引用里的尺寸被改：密文长度先对不上（INTEGRITY_FAILED），目标被删。
        val wrongCipherSize = newFile("wcs-out.bin")
        assertCryptoFailure227(AttachmentCryptoFailure.INTEGRITY_FAILED) {
            EncryptedAttachmentCrypto.decrypt(
                encrypted.file,
                wrongCipherSize,
                encrypted.reference().copy(cipherSize = encrypted.cipherSize + 1),
            )
        }
        assertFalse(wrongCipherSize.exists(), "cipher size mismatch deletes target")
        // 明文尺寸被改：解密后长度对不上，一样是完整性失败。
        val wrongPlainSize = newFile("wps-out.bin")
        assertCryptoFailure227(AttachmentCryptoFailure.INTEGRITY_FAILED) {
            EncryptedAttachmentCrypto.decrypt(
                encrypted.file,
                wrongPlainSize,
                encrypted.reference().copy(plainSize = encrypted.plainSize + 1),
            )
        }
        // 错 key、坏 base64、短 iv 各走各的失败码。
        val wrongKey = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        assertCryptoFailure227(AttachmentCryptoFailure.INTEGRITY_FAILED) {
            EncryptedAttachmentCrypto.decrypt(
                encrypted.file,
                newFile("wk-out.bin"),
                encrypted.reference().copy(keyBase64 = wrongKey),
            )
        }
        assertCryptoFailure227(AttachmentCryptoFailure.INVALID_REFERENCE) {
            EncryptedAttachmentCrypto.decrypt(
                encrypted.file,
                newFile("b64-out.bin"),
                encrypted.reference().copy(keyBase64 = "!!!not-base64!!!"),
            )
        }
        val shortIv = Base64.getEncoder().encodeToString(ByteArray(8) { 3 })
        assertCryptoFailure227(AttachmentCryptoFailure.INVALID_REFERENCE) {
            EncryptedAttachmentCrypto.decrypt(
                encrypted.file,
                newFile("iv-out.bin"),
                encrypted.reference().copy(ivBase64 = shortIv),
            )
        }
        // 缓存明文校验：原文有效；同长度改内容、追加字节、文件消失都无效。
        val reference = encrypted.reference()
        assertTrue(EncryptedAttachmentCrypto.isValidCachedPlaintext(target, reference), "decrypted is valid")
        target.writeBytes(byteArrayOf(0x43))
        assertFalse(EncryptedAttachmentCrypto.isValidCachedPlaintext(target, reference), "same size, other byte")
        target.appendBytes(byteArrayOf(0x44))
        assertFalse(EncryptedAttachmentCrypto.isValidCachedPlaintext(target, reference), "appended byte")
        assertFalse(
            EncryptedAttachmentCrypto.isValidCachedPlaintext(File(tempDir, "missing.bin"), reference),
            "missing file",
        )
    }
}
