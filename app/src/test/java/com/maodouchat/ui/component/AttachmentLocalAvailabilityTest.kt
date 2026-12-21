package com.maodouchat.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.util.MediaCache
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AttachmentLocalAvailabilityTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun hasLocalUriSchemeDetectsOnlyLocalSchemes() {
        assertTrue(MediaCache.hasLocalUriScheme("file:///tmp/a.jpg"))
        assertTrue(MediaCache.hasLocalUriScheme("FILE:///tmp/a.jpg"))
        assertTrue(MediaCache.hasLocalUriScheme("content://com.example/1"))
        assertTrue(MediaCache.hasLocalUriScheme("android.resource://pkg/1"))

        assertFalse(MediaCache.hasLocalUriScheme("maodou-attachment://att-1"))
        assertFalse(MediaCache.hasLocalUriScheme("https://example.com/a.jpg"))
        assertFalse(MediaCache.hasLocalUriScheme(""))
        assertFalse(MediaCache.hasLocalUriScheme(" file:///tmp/a.jpg"))
    }

    @Test
    fun shortCircuitsWithoutIoForLockedNullOrRemote() {
        var lockedResult: Boolean? = null
        var noAttachmentResult: Boolean? = null
        var remoteResult: Boolean? = null

        compose.setContent {
            MaterialTheme {
                lockedResult = rememberAttachmentNeedsDownload(
                    presentationId = "m1",
                    attachmentId = "att-1",
                    mediaContent = "maodou-attachment://att-1",
                    viewOnceLocked = true,
                )
                noAttachmentResult = rememberAttachmentNeedsDownload(
                    presentationId = "m2",
                    attachmentId = null,
                    mediaContent = "maodou-attachment://att-2",
                )
                remoteResult = rememberAttachmentNeedsDownload(
                    presentationId = "m3",
                    attachmentId = "att-3",
                    mediaContent = "maodou-attachment://att-3",
                )
            }
        }
        compose.waitForIdle()

        assertEquals(false, lockedResult)
        assertEquals(false, noAttachmentResult)
        assertEquals(true, remoteResult)
    }

    @Test
    fun checksLocalFileOnIoAndResetsWhenKeyChanges() {
        val tempFile = File.createTempFile("maodou-media-check-", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val missingFile = File(tempFile.parentFile, "missing-${System.nanoTime()}.jpg")
        val emptyFile = File.createTempFile("maodou-media-empty-", ".jpg").apply {
            deleteOnExit()
        }

        var presentationId by mutableStateOf("m-missing")
        var mediaUri by mutableStateOf(missingFile.toURI().toString())
        var result: Boolean? = null

        compose.setContent {
            MaterialTheme {
                result = rememberAttachmentNeedsDownload(
                    presentationId = presentationId,
                    attachmentId = "att-local",
                    mediaContent = mediaUri,
                )
            }
        }

        compose.waitUntil(5_000) { result == true }
        assertEquals(true, result)

        // 切到存在且非空的本地文件：应立即归位为 false。
        presentationId = "m-exists"
        mediaUri = tempFile.toURI().toString()
        compose.waitForIdle()
        assertEquals(false, result)

        // 0 字节文件在 IO 校验后应判定为需要下载。
        presentationId = "m-empty"
        mediaUri = emptyFile.toURI().toString()
        compose.waitForIdle()
        compose.waitUntil(5_000) {
            compose.waitForIdle()
            result == true
        }
        assertEquals(true, result)
    }
}
