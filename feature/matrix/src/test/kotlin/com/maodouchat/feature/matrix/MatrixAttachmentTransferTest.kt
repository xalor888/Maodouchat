package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixAttachment
import com.maodouchat.feature.matrix.domain.MatrixAttachmentPolicy
import com.maodouchat.feature.matrix.domain.MatrixAttachmentTransfer
import com.maodouchat.feature.matrix.domain.MatrixDownloadResult
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixUploadResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixAttachmentTransferTest {

    @Test
    fun `image upload reaches the sdk uploader`() = runTest {
        var uploaded: MatrixAttachment? = null
        val transfer = MatrixAttachmentTransfer(
            uploader = { _, attachment ->
                uploaded = attachment
                MatrixSdkResult.Success(Unit)
            },
            downloader = { null },
        )
        val result = transfer.upload("!room:server", image())
        assertEquals(MatrixUploadResult.Uploaded, result)
        assertEquals("photo.png", uploaded?.fileName)
        assertEquals(MatrixAttachment.Kind.IMAGE, uploaded?.kind)
    }

    @Test
    fun `oversized file is rejected before upload`() = runTest {
        var called = false
        val transfer = MatrixAttachmentTransfer(
            uploader = { _, _ ->
                called = true
                MatrixSdkResult.Success(Unit)
            },
            downloader = { null },
        )
        val result = transfer.upload(
            "!room:server",
            image(size = MatrixAttachmentPolicy.MAX_SIZE_BYTES + 1),
        )
        assertTrue(result is MatrixUploadResult.Rejected)
        assertTrue((result as MatrixUploadResult.Rejected).reason.contains("文件过大"))
        assertEquals(false, called)
    }

    @Test
    fun `unsupported image mime is rejected`() = runTest {
        val transfer = MatrixAttachmentTransfer(
            uploader = { _, _ -> MatrixSdkResult.Success(Unit) },
            downloader = { null },
        )
        val result = transfer.upload(
            "!room:server",
            image(mime = "image/svg+xml"),
        )
        assertTrue(result is MatrixUploadResult.Rejected)
    }

    @Test
    fun `upload failure keeps the sdk reason`() = runTest {
        val transfer = MatrixAttachmentTransfer(
            uploader = { _, _ -> MatrixSdkResult.Failure("M_TOO_LARGE") },
            downloader = { null },
        )
        val result = transfer.upload("!room:server", image())
        assertEquals(MatrixUploadResult.Failed("M_TOO_LARGE"), result)
    }

    @Test
    fun `download success empty failure and size limit`() = runTest {
        val payload = byteArrayOf(1, 2, 3, 4)
        val success = MatrixAttachmentTransfer(
            uploader = { _, _ -> MatrixSdkResult.Success(Unit) },
            downloader = { payload },
        )
        val downloaded = success.download("mxc://server/id")
        assertTrue(downloaded is MatrixDownloadResult.Downloaded)
        assertArrayEquals(payload, (downloaded as MatrixDownloadResult.Downloaded).bytes)

        val empty = MatrixAttachmentTransfer(
            uploader = { _, _ -> MatrixSdkResult.Success(Unit) },
            downloader = { ByteArray(0) },
        ).download("mxc://server/id")
        assertEquals(MatrixDownloadResult.Empty, empty)

        val failed = MatrixAttachmentTransfer(
            uploader = { _, _ -> MatrixSdkResult.Success(Unit) },
            downloader = { null },
        ).download("mxc://server/id")
        assertTrue(failed is MatrixDownloadResult.Failed)

        val tooLarge = success.download("mxc://server/id", maxBytes = 3)
        assertEquals(MatrixDownloadResult.TooLarge, tooLarge)
    }

    @Test
    fun `attachment policy formats sizes`() {
        assertEquals("512 B", MatrixAttachmentPolicy.formatBytes(512))
        assertEquals("1.5 KB", MatrixAttachmentPolicy.formatBytes(1536))
        assertEquals("2.0 MB", MatrixAttachmentPolicy.formatBytes(2 * 1024 * 1024))
    }

    private fun image(
        size: Long = 1024,
        mime: String = "image/png",
    ) = MatrixAttachment(
        path = "/tmp/photo.png",
        fileName = "photo.png",
        mimeType = mime,
        size = size,
        width = 640,
        height = 480,
        kind = MatrixAttachment.Kind.IMAGE,
    )
}
