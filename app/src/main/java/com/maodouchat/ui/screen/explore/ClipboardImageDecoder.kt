package com.maodouchat.ui.screen.explore

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.InputStream

/**
 * 剪贴板图片解码入口。两条粘贴路径（发现页发帖 / 会话发送）共用，
 * 保证采样策略只有一份实现。
 */
internal fun decodeClipboardBitmap(
    openStream: () -> InputStream?,
    maxSide: Int = CLIPBOARD_IMAGE_MAX_SIDE,
): Bitmap? {
    if (maxSide <= 0) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream()?.use { stream -> BitmapFactory.decodeStream(stream, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = clipboardDecodeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
    }
    return openStream()?.use { BitmapFactory.decodeStream(it, null, options) }
}

/**
 * 粘贴图落盘前的解码上限：只用于预览/发送，不保留相机原图分辨率。
 */
internal const val CLIPBOARD_IMAGE_MAX_SIDE = 2048

/**
 * 按最长边倍增 2 的幂，直到采样后最长边 ≤ [maxSide]。
 * 尺寸/上限非正时返回 1，交给调用方按原图处理。
 */
internal fun clipboardDecodeSampleSize(width: Int, height: Int, maxSide: Int = CLIPBOARD_IMAGE_MAX_SIDE): Int {
    if (width <= 0 || height <= 0 || maxSide <= 0) return 1
    var sample = 1
    while (maxOf(width / sample, height / sample) > maxSide) {
        if (sample > Int.MAX_VALUE / 2) return sample
        sample *= 2
    }
    return sample
}
