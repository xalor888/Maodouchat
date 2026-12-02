package com.maodouchat.ui.screen.contacts

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.maodouchat.domain.contacts.QrPayloadParser
import com.maodouchat.domain.contacts.QrParsedPayload
import com.maodouchat.util.QrCodeGenerator
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * W32 联系人簇补验：`MyQrCodeScreen` 保存到相机的 PNG 必须真的能被扫码器读回来。
 *
 * 这里不用像素尺寸/非空白这种弱断言——直接走与扫码端同一条 ZXing 解码路径，
 * 把生成出来的 bitmap 还原成文本，再要求它等价于 `maodouchat:user:<当前账号 id>`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MyQrCodeBitmapScanabilityTest {

    private fun decode(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source = RGBLuminanceSource(width, height, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        return runCatching { MultiFormatReader().decode(binary).text }.getOrNull()
    }

    @Test
    fun `a generated user qr decodes back to the same user payload`() {
        val userId = "u_82248a95-d4fb-4d4a-a0d9-1b20e247392a"
        val payload = QrCodeGenerator.encodeUserQrPayload(userId)
        val bitmap = assertNotNull(QrCodeGenerator.generateBitmap(payload, 600), "二维码生成不得返回 null")

        assertEquals(600, bitmap.width)
        assertEquals(600, bitmap.height)

        val decoded = decode(bitmap)
        assertEquals(payload, decoded, "保存后的二维码必须扫回同一 userId")

        val parsed = QrPayloadParser.parse(decoded.orEmpty())
        assertTrue(parsed is QrParsedPayload.User, "扫码结果必须被识别为 user 载荷")
        assertEquals(userId, (parsed as QrParsedPayload.User).userId)
    }

    @Test
    fun `a qr survives a png round trip without losing its payload`() {
        val userId = "u_98c4648f-4fa9-49ad-a514-464be850e698"
        val payload = QrCodeGenerator.encodeUserQrPayload(userId)
        val bitmap = assertNotNull(QrCodeGenerator.generateBitmap(payload, 600))

        val png = java.io.ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png), "PNG 编码必须成功")
        val bytes = png.toByteArray()
        assertTrue(bytes.size > 1000, "导出的 PNG 不应是空白/极小文件：${bytes.size}B")

        val decodedBytes = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull(decodedBytes, "保存下来的 PNG 必须可被系统重新解码")
        assertEquals(payload, decode(decodedBytes))
    }
}
