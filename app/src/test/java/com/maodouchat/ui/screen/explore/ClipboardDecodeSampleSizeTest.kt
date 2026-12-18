package com.maodouchat.ui.screen.explore

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P1-UI-10：粘贴图解码必须设 inSampleSize。
 *
 * 改前两条粘贴路径都直接 `BitmapFactory.decodeStream(stream)`，4000×3000 相机照片
 * 会按原尺寸解到 ARGB_8888（约 48MB）。判据：8000×6000 源图解码后最长边 ≤ 2048，
 * 且采样因子保持 2 的幂、纵横比不变。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardDecodeSampleSizeTest {

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(android.graphics.Color.WHITE)
        val out = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test
    fun sampleSizeKeepsLongestSideWithinLimit() {
        assertEquals(4, clipboardDecodeSampleSize(8000, 6000, 2048))
        assertEquals(1, clipboardDecodeSampleSize(1600, 1200, 2048))
        assertEquals(1, clipboardDecodeSampleSize(0, 1200, 2048))
    }

    @Test
    fun decodeKeepsTheBitmapWithinTheRequestedSize() {
        val bytes = png(8000, 6000)
        var streams = 0
        val bitmap = kotlin.test.assertNotNull(
            decodeClipboardBitmap(
                openStream = {
                    streams++
                    ByteArrayInputStream(bytes) as InputStream
                },
                maxSide = 2048,
            ),
            "解码不得返回 null",
        )
        try {
            assertEquals("应先 bounds 再 decode，各开一次流", 2, streams)
            assertTrue(
                "解码后最长边必须 ≤ 2048，实际 ${bitmap.width}×${bitmap.height}",
                maxOf(bitmap.width, bitmap.height) <= 2048,
            )
            assertEquals("纵横比必须保持 4:3", 4f / 3f, bitmap.width.toFloat() / bitmap.height, 0.01f)
        } finally {
            bitmap.recycle()
        }
    }
}
