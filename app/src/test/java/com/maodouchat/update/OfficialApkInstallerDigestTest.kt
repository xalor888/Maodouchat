package com.maodouchat.update

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OfficialApkInstallerDigestTest {

    @Test
    fun `digest failure mid-file does not poison the next apk hash`() {
        val file = Files.createTempFile("apk-digest", ".bin").toFile()
        val bytes = "official apk bytes".toByteArray()
        try {
            file.writeBytes(bytes)
            val digest = PoisonOnceDigest()

            try {
                OfficialApkInstaller.sha256FileHex(file, digest)
                fail("第一次摘要应抛出注入异常")
            } catch (_: IOException) {
                // expected
            }

            assertEquals(
                "异常路径必须复位摘要，第二次 APK 摘要仍应正确",
                sha256Hex(bytes),
                OfficialApkInstaller.sha256FileHex(file, digest),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `digest failure mid-signature does not poison the next signer hash`() {
        val signature = "official signer certificate".toByteArray()
        val digest = PoisonOnceDigest()

        try {
            OfficialApkInstaller.sha256Hex(signature, digest)
            fail("第一次签名摘要应抛出注入异常")
        } catch (_: IOException) {
            // expected
        }

        assertEquals(
            "异常路径必须复位摘要，第二次签名摘要仍应正确",
            sha256Hex(signature),
            OfficialApkInstaller.sha256Hex(signature, digest),
        )
    }

    @Test
    fun `apk download cap rejects the first byte above the limit`() {
        assertFalse(OfficialApkInstaller.exceedsApkSizeLimit(OfficialApkInstaller.MAX_APK_BYTES))
        assertTrue(OfficialApkInstaller.exceedsApkSizeLimit(OfficialApkInstaller.MAX_APK_BYTES + 1))
    }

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
}
