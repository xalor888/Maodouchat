package com.maodouchat.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.maodouchat.domain.messaging.LocalGifItem

/**
 * 本机 GIF 扫描的结果。
 *
 * @param items 扫到的本机 GIF（被拒绝时为空）
 * @param denied 是否**被系统拒绝**（权限不足）。`denied = true` 时 UI 必须提示
 *   「需要相册权限」，不能显示空白列表——用户会以为设备上根本没有 GIF。
 */
data class GifScanResult(
    val items: List<LocalGifItem>,
    val denied: Boolean,
)

/**
 * 权限状态变化后，GIF 列表该做什么。
 *
 * - [RESCAN]：拿到权限 → **重扫**本机 GIF（授权回调后要立刻能看见列表）；
 * - [CLEAR]：没有权限 → 清空列表（并提示需要权限），不要去查 MediaStore。
 */
enum class GifRefreshAction {
    RESCAN,
    CLEAR,
}

/**
 * 扫描本机 MediaStore 中的 GIF（只读，不上传）。
 *
 * 权限不足时**不吞** SecurityException：调用方必须能区分「本机没有 GIF」和
 * 「没有相册读权限」，否则 UI 只能显示空列表——用户会以为设备上根本没有 GIF，
 * 而真实原因只是没拿到权限（这正是「授予权限」按钮看起来是死按钮的另一半原因）。
 * 其它异常（个别 ROM 的 provider 崩溃等）仍按「查不到」处理。
 */
object GifLibrary {
    /**
     * 权限状态变化后的动作。抽成纯函数是为了能钉死「授权 → 重扫」这条路径：
     * 之前 `granted` 是组合期算出来的普通值，系统权限弹窗关掉后没人通知弹窗
     * 「权限变了」，列表就一直停在授权前的样子。
     */
    fun refreshAction(granted: Boolean): GifRefreshAction =
        if (granted) GifRefreshAction.RESCAN else GifRefreshAction.CLEAR

    /**
     * 执行一次扫描并把结果分类：**权限被拒**和「设备上确实没有 GIF」必须能区分开。
     *
     * @param query 真正的查询（由调用方决定跑在哪个线程）
     */
    fun classifyScan(query: () -> List<LocalGifItem>): GifScanResult {
        return try {
            GifScanResult(items = query(), denied = false)
        } catch (security: SecurityException) {
            GifScanResult(items = emptyList(), denied = true)
        }
    }

    /**
     * 扫描本机 GIF 所需的读权限。
     *
     * - API 33+：`READ_MEDIA_IMAGES`（GIF 归图片媒体）；
     * - API 34+：同时申请 `READ_MEDIA_VISUAL_USER_SELECTED`——用户在系统弹窗里选
     *   「仅允许部分照片」时授予的是它，此时仍能扫到被选中的那部分 GIF；
     * - 更早：外部存储读权限。
     */
    @SuppressLint("InlinedApi") // 权限常量只是字符串；低于对应 API 的设备会忽略未知权限
    fun requiredReadPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** 是否已拿到「能扫到 GIF」的读权限（任一相关权限被授予即可）。 */
    fun hasReadPermission(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        val app = context.applicationContext
        return requiredReadPermissions(sdkInt).any {
            androidx.core.content.ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun queryLocalGifs(context: Context, limit: Int = 200): List<LocalGifItem> {
        val resolver = context.applicationContext.contentResolver
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE
        )
        val selection = "${MediaStore.Images.Media.MIME_TYPE}=?"
        val selectionArgs = arrayOf("image/gif")
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        val out = ArrayList<LocalGifItem>(64)
        try {
            @Suppress("Recycle") // 资源由 `?.use` 关闭；lint 的 Recycle 检测不识别安全调用形态（人工核实）
            resolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                while (cursor.moveToNext() && out.size < limit) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol)?.takeIf { it.isNotBlank() } ?: "gif_$id"
                    val size = cursor.getLong(sizeCol).coerceAtLeast(0L)
                    val date = cursor.getLong(dateCol).coerceAtLeast(0L)
                    val uri = ContentUris.withAppendedId(collection, id)
                    out += LocalGifItem(
                        id = id.toString(),
                        uriString = uri.toString(),
                        displayName = name,
                        sizeBytes = size,
                        dateAddedSec = date
                    )
                }
            }
        } catch (security: SecurityException) {
            throw security
        } catch (_: Exception) {
            // 查不到就当没有 GIF：不让个别 ROM 的 provider 异常打断整个弹窗
        }
        return out
    }
}
