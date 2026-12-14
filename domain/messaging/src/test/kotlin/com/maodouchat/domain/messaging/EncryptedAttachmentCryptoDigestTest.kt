package com.maodouchat.domain.messaging

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.io.TempDir

class EncryptedAttachmentCryptoDigestTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun `digest failure mid-read does not poison the next cached plaintext check`() {
        val body = "cached attachment body".toByteArray()
        val file = File(tempDir, "cached.bin").apply { writeBytes(body) }
        val reference = referenceFor(file, body)
        val digest = PoisonOnceDigest()

        assertFalse(
            EncryptedAttachmentCrypto.isValidCachedPlaintext(file, reference, digest),
            "第一次校验应因注入的摘要异常返回 false",
        )
        assertTrue(
            EncryptedAttachmentCrypto.isValidCachedPlaintext(file, reference, digest),
            "异常路径必须复位摘要，第二次校验仍应判有效",
        )
    }

    @Test
    fun `cancellation from digest is rethrown`() {
        val body = "cached attachment body".toByteArray()
        val file = File(tempDir, "cancelled.bin").apply { writeBytes(body) }

        assertFailsWith<CancellationException> {
            EncryptedAttachmentCrypto.isValidCachedPlaintext(
                file,
                referenceFor(file, body),
                CancellingDigest(),
            )
        }
    }

    private fun referenceFor(file: File, body: ByteArray) = EncryptedAttachmentReference(
        attachmentId = "att_12345678901234567890",
        keyBase64 = "AA==",
        ivBase64 = "AA==",
        cipherSha256 = "0".repeat(64),
        plainSha256 = sha256Hex(body),
        cipherSize = 17L,
        fileName = file.name,
        mimeType = "application/octet-stream",
        plainSize = body.size.toLong(),
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }

    private class PoisonOnceDigest : MessageDigest("SHA-256") {
        private val delegate = MessageDigest.getInstance("SHA-256")
        private var poisoned = false

        override fun engineUpdate(input: ByteArray, offset: Int, len: Int) {
            delegate.update(input, offset, len)
            if (!poisoned) {
                poisoned = true
                throw IOException("injected digest failure")
            }
        }

        override fun engineUpdate(input: Byte) = delegate.update(input)

        override fun engineDigest(): ByteArray = delegate.digest()

        override fun engineReset() = delegate.reset()
    }

    private class CancellingDigest : MessageDigest("SHA-256") {
        override fun engineUpdate(input: ByteArray, offset: Int, len: Int) {
            throw CancellationException("cancelled")
        }

        override fun engineUpdate(input: Byte) {
            throw CancellationException("cancelled")
        }

        override fun engineDigest(): ByteArray = ByteArray(0)

        override fun engineReset() = Unit
    }
}
