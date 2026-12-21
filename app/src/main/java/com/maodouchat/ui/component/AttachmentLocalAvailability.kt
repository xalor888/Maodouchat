package com.maodouchat.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.util.MediaCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 异步判断本地附件是否缺失并需要发起下载。
 *
 * 组合期只做纯 URI scheme 判断，避免在主线程同步执行 `File.isFile` / `length` /
 * `openAssetFileDescriptor`：
 * - 无 `attachmentId` 或阅后即焚已锁定：直接返回 `false`（零 IO）；
 * - 非 `file` / `content` / `android.resource`（如 `maodou-attachment://`、空串、远程 URL）：
 *   直接返回 `true`（零 IO）；
 * - 本地 URI scheme：在 `Dispatchers.IO` 上调用 [MediaCache.isReadableLocalUri]；
 *   默认乐观置 `false` 避免已下载媒体首帧闪烁下载态，校验失败再切换为 `true` 并触发下载。
 *   key 变化时立即重置，不沿用上一条消息的旧结果。
 */
@Composable
internal fun rememberAttachmentNeedsDownload(
    presentationId: String,
    attachmentId: String?,
    mediaContent: String,
    viewOnceLocked: Boolean = false,
): Boolean {
    if (viewOnceLocked || attachmentId == null) return false
    if (!MediaCache.hasLocalUriScheme(mediaContent)) return true
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val state = remember(presentationId, attachmentId, mediaContent) {
        mutableStateOf(false)
    }
    LaunchedEffect(state, presentationId, attachmentId, mediaContent, appContext) {
        state.value = withContext(Dispatchers.IO) {
            !MediaCache.isReadableLocalUri(appContext, mediaContent)
        }
    }
    return state.value
}
