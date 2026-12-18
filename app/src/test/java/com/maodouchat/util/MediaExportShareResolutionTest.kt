package com.maodouchat.util

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P1-UI-09 回归：系统分享不得把 `file://` 原样交给 Android 7+，也不得静默吞掉不可读的 URI。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MediaExportShareResolutionTest {

    private lateinit var context: Context

    private fun clearFileProviderRootCache() {
        val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    @Before
    fun setUp() {
        // FileProvider 的 PathStrategy 按 authority 静态缓存；同一 JVM 里其他用例的
        // 临时 cacheDir 会先占位。每个用例前清掉缓存，保证解析的是本次 Application。
        clearFileProviderRootCache()
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        // 不把本次 Robolectric 的临时 cacheDir 留给后续测试类。
        clearFileProviderRootCache()
    }

    @Test
    fun `readable file uri resolves through the app file provider`() {
        val file = File(context.cacheDir, "maodouchat_media/p1-ui-09-share.mp4")
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(16) { 1 })

        assertTrue("前置：文件本地可读", MediaCache.isReadableLocalUri(context, Uri.fromFile(file).toString()))
        val resolved = MediaExport.resolveReadableUri(context, Uri.fromFile(file).toString())

        assertNotNull("缓存目录内的可读文件必须能解析出分享 URI", resolved)
        assertNotEquals("分享 URI 不能是 file://", "file", resolved!!.scheme)
        assertEquals("content", resolved.scheme)
        assertEquals("${context.packageName}.fileprovider", resolved.authority)
    }

    @Test
    fun `unreadable content uri resolves to null and share reports failure`() {
        val raw = "content://com.example.missing/media/p1-ui-09.mp4"

        assertNull(MediaExport.resolveReadableUri(context, raw))
        assertFalse(MediaExport.share(context, raw, "video/mp4", "Share"))
    }
}
