package com.maodouchat.ui.screen.contacts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.util.QrCodeGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * 相册解码端到端回归：长截图里的二维码必须经「按原始宽高等比缩放到最长边 ≤1600」后仍能解出。
 * 旧实现 setTargetSize(1600, 1600) 会把非正方形截图拉伸变形。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanGalleryQrDecodeTest {

    private fun state(context: Context) = ScanScreenUiState(
        context = context,
        scope = CoroutineScope(Dispatchers.Unconfined),
        onBack = {},
        onAddContact = {},
        onOpenChat = {},
        onJoinGroupInvite = {},
        safetyTrustedMsg = "",
        safetyTrustFailedMsg = "",
    )

    private fun decodeScreenshot(
        width: Int,
        height: Int,
        payload: String,
    ): String? {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val qr = assertNotNull(QrCodeGenerator.generateBitmap(payload, size = 420))
        val screenshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(screenshot).apply {
            drawColor(Color.WHITE)
            drawBitmap(
                qr,
                ((width - qr.width) / 2).toFloat(),
                ((height - qr.height) / 2).toFloat(),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        }
        val file = File(context.cacheDir, "scan-gallery-${width}x$height.png")
        file.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return state(context).decodeQrFromImage(context, Uri.fromFile(file))
    }

    @Test
    fun `wide 3000x1000 screenshot decodes its qr after proportional downscale`() {
        val payload = QrCodeGenerator.encodeUserQrPayload("u_wide_scan_probe")
        assertEquals(payload, decodeScreenshot(3000, 1000, payload))
    }

    @Test
    fun `tall 1000x3000 screenshot decodes its qr after proportional downscale`() {
        val payload = QrCodeGenerator.encodeUserQrPayload("u_tall_scan_probe")
        assertEquals(payload, decodeScreenshot(1000, 3000, payload))
    }
}
