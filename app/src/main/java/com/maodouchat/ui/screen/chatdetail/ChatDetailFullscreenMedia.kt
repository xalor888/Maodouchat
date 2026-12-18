package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.widget.Toast
import androidx.core.net.toUri
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.viewinterop.AndroidView
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.util.MediaCache
import com.maodouchat.util.MediaExport
import com.maodouchat.domain.conversation.MediaViewerPolicy
import com.maodouchat.ui.component.SecretDialogWindowPrivacy

/**
 * 全屏媒体查看器（G76 从 `ChatDetailRoute.kt` 拆出，原 207 行 = 图片 116 + 视频 91）。
 *
 * 两个 `@Composable`：全屏图片（缩放 + 保存/分享）与全屏视频（播放 + 进度 + 保存/分享）。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * 所需输入全部经参数显式传入，`Context` 只用 `LocalContext.current`。纯搬移，不改判断。
 *
 * @param onDismiss 关闭查看器（原 `onDismiss()` / `onDismiss()`）
 */
@Composable
internal fun FullscreenImageDialog(
    msg: Message,
    isSecretChat: Boolean,
    onDismiss: () -> Unit,
    // 仅供 JVM/Robolectric 测试注入可观察的分享实现；生产走 MediaExport.share。
    shareMedia: (Context, String, String?, String) -> Boolean = { ctx, rawUri, mime, title ->
        MediaExport.share(ctx, rawUri, mime, title)
    },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imageSharing by remember { mutableStateOf(false) }
    val mediaExportBlockedTip = stringResource(R.string.secret_chat_media_export_blocked)
    val mediaExportNeedCacheTip = stringResource(R.string.media_export_need_cache)
    val mediaExportSavedTip = stringResource(R.string.media_export_saved)
    val mediaSaveFailedTip = stringResource(R.string.media_export_save_failed)
    val commonShareTitle = stringResource(R.string.common_share)
    val mediaShareFailedTip = stringResource(R.string.media_export_share_failed)
    val mediaSavedTip = stringResource(R.string.media_saved)
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = if (isSecretChat) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        )
    ) {
        SecretDialogWindowPrivacy(isSecretChat = isSecretChat)
        val meta = remember(msg.id, msg.content) { msg.parsedMeta() }
        val mime = MediaViewerPolicy.defaultMime(msg.type.name, meta.fileMimeType)
        val displayName = MediaViewerPolicy.defaultFileName(
            msg.type.name,
            meta.fileName,
            mime
        )
        val localOk = remember(msg.content) {
            com.maodouchat.util.MediaCache.isReadableLocalUri(context, msg.parsedContent())
        }
        val imageSecretPayload = remember(isSecretChat, msg.chatId) {
            if (isSecretChat) {
                com.maodouchat.core.model.FrequencyWatermark.buildPayload(
                    com.maodouchat.session.CurrentSession.ownerUserId(),
                    msg.chatId,
                    com.maodouchat.watermark.DeviceHint.androidId(context),
                )
            } else {
                null
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            com.maodouchat.ui.component.ZoomableAsyncImage(
                model = msg.parsedContent(),
                contentDescription = stringResource(R.string.chat_fullscreen_image),
                onSingleTap = { onDismiss() },
                secretPayload = imageSecretPayload,
            )
            IconButton(
                onClick = { onDismiss() },
                // 54dp 触摸框对齐 TG：PhotoViewer 的关闭键就是 ActionBar 返回键帧
                // `LayoutHelper.createFrame(54, 54, ...)`（ui/ActionBar/ActionBar.java:399）。
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MaodouDesign.Spacing.lg)
                    .size(MaodouDesign.Size.navIconTarget)
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_close), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconLarge))
            }
            FullscreenImageActionBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                onSave = {
                    if (isSecretChat == true) {
                        Toast.makeText(context, mediaExportBlockedTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenImageActionBar
                    }
                    if (!localOk || !MediaViewerPolicy.canExportLocal(
                            localOk,
                            secretChat = isSecretChat == true,
                            exportBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_MEDIA_EXPORT_BLOCK)
                        )) {
                        Toast.makeText(context, mediaExportNeedCacheTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenImageActionBar
                    }
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            com.maodouchat.util.MediaExport.saveToGallery(
                                context = context,
                                rawUri = msg.parsedContent(),
                                mimeType = mime,
                                displayName = displayName
                            )
                        }
                        Toast.makeText(
                            context,
                            if (ok) mediaExportSavedTip else mediaSaveFailedTip,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onShare = {
                    if (imageSharing) return@FullscreenImageActionBar
                    if (isSecretChat == true) {
                        imageSharing = false
                        Toast.makeText(context, mediaExportBlockedTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenImageActionBar
                    }
                    if (!localOk || !MediaViewerPolicy.canShareLocal(
                            localOk,
                            secretChat = isSecretChat == true,
                            exportBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_MEDIA_EXPORT_BLOCK)
                        )) {
                        imageSharing = false
                        Toast.makeText(context, mediaExportNeedCacheTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenImageActionBar
                    }
                    imageSharing = true
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                shareMedia(
                                    context,
                                    msg.parsedContent(),
                                    mime,
                                    commonShareTitle,
                                )
                            }
                            withContext(Dispatchers.Main) {
                                if (!ok) {
                                    Toast.makeText(context, mediaShareFailedTip, Toast.LENGTH_SHORT).show()
                                }
                            }
                        } finally {
                            imageSharing = false
                        }
                    }
                },
            )
        }
    }}

/**
 * 全屏图片底栏。抽成独立 `@Composable` 仅为几何守卫可直接量；
 * 保存/分享键的最小触摸高对齐 TG caption 发送键的 48dp
 * （`ui/Components/PhotoViewerCaptionEnterView.java:384` 的 `createLinear(48, 48, ...)`）。
 */
@Composable
internal fun FullscreenImageActionBar(
    onSave: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            stringResource(R.string.media_viewer_hint),
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelSmall
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
        Row(
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sectionGap),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onSave,
                modifier = Modifier
                    .testTag(FULLSCREEN_SAVE_BUTTON_TAG)
                    .heightIn(min = MaodouDesign.Size.minTouchTarget),
            ) {
                Text(stringResource(R.string.common_save), color = Color.White)
            }
            TextButton(
                onClick = onShare,
                modifier = Modifier
                    .testTag(FULLSCREEN_SHARE_BUTTON_TAG)
                    .heightIn(min = MaodouDesign.Size.minTouchTarget),
            ) {
                Text(stringResource(R.string.common_share), color = Color.White)
            }
        }
    }
}

/**
 * 全屏视频播放器（与 [FullscreenImageDialog] 同源于 `ChatDetailRoute` 的全屏媒体块）。
 */
@Composable
internal fun FullscreenVideoDialog(
    msg: Message,
    isSecretChat: Boolean,
    onDismiss: () -> Unit,
    // 仅供 JVM/Robolectric 测试注入可观察的存盘实现；生产走 MediaExport.saveToGallery。
    saveMedia: (Context, String, String?, String) -> Boolean = { ctx, rawUri, mime, name ->
        MediaExport.saveToGallery(ctx, rawUri, mime, name)
    },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videoSaving by remember { mutableStateOf(false) }
    val mediaExportBlockedTip = stringResource(R.string.secret_chat_media_export_blocked)
    val mediaExportNeedCacheTip = stringResource(R.string.media_export_need_cache)
    val mediaExportSavedTip = stringResource(R.string.media_export_saved)
    val mediaSaveFailedTip = stringResource(R.string.media_export_save_failed)
    val commonShareTitle = stringResource(R.string.common_share)
    val mediaShareFailedTip = stringResource(R.string.media_export_share_failed)
    val mediaSavedTip = stringResource(R.string.media_saved)
    val mediaSaveFailedVideoTip = stringResource(R.string.media_save_failed)
    val videoContent = msg.content
    // 0.82：视频保存到相册所需 meta
    val videoMeta = remember(msg.id, msg.content) { msg.parsedMeta() }
    val videoMime = MediaViewerPolicy.defaultMime("VIDEO", videoMeta.fileMimeType)
    val videoName = MediaViewerPolicy.defaultFileName("VIDEO", videoMeta.fileName, videoMime)
    val videoLocalOk = remember(msg.content) {
        com.maodouchat.util.MediaCache.isReadableLocalUri(context, videoContent)
    }
    LaunchedEffect(videoContent) {
        if (videoContent.isNullOrBlank()) onDismiss()
    }
    if (videoContent.isNullOrBlank()) return
    // 9.150：引用放入 remember 状态，避免内容重组时被重置为 null 导致 onDispose 跳过 stopPlayback
    val videoViewRef = remember { mutableStateOf<android.widget.VideoView?>(null) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = if (isSecretChat) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        )
    ) {
        SecretDialogWindowPrivacy(isSecretChat = isSecretChat)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                factory = {
                    android.widget.VideoView(it).apply {
                        videoViewRef.value = this
                        setVideoURI(videoContent.toUri())
                        setOnCompletionListener { onDismiss() }
                        setOnErrorListener { _, _, _ -> onDismiss(); true }
                        start()
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose {
                    // 用户关闭/系统退出时，确保 MediaPlayer 释放，避免原生资源泄漏与后台继续出声
                    videoViewRef.value?.stopPlayback()
                    videoViewRef.value = null
                    onDismiss()
                }
            }
            IconButton(
                onClick = { onDismiss() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MaodouDesign.Spacing.lg)
                    .size(MaodouDesign.Size.navIconTarget)
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_close), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconLarge))
            }
            // 0.82：视频保存到相册
            FullscreenVideoActionBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                onSave = {
                    if (videoSaving) return@FullscreenVideoActionBar
                    if (isSecretChat == true) {
                        videoSaving = false
                        Toast.makeText(context, mediaExportBlockedTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenVideoActionBar
                    }
                    if (!videoLocalOk || !MediaViewerPolicy.canExportLocal(
                            videoLocalOk,
                            secretChat = isSecretChat == true,
                            exportBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_MEDIA_EXPORT_BLOCK)
                        )) {
                        videoSaving = false
                        Toast.makeText(context, mediaExportNeedCacheTip, Toast.LENGTH_SHORT).show()
                        return@FullscreenVideoActionBar
                    }
                    videoSaving = true
                    scope.launch {
                        try {
                            val saved = withContext(Dispatchers.IO) {
                                saveMedia(
                                    context,
                                    videoContent,
                                    videoMime,
                                    videoName,
                                )
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    if (saved) mediaSavedTip else mediaSaveFailedVideoTip,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } finally {
                            videoSaving = false
                        }
                    }
                },
            )
        }
    }}

/**
 * 全屏视频底栏（仅 Save）。与图片底栏同一 TG 依据：caption 发送键 48×48
 * （`ui/Components/PhotoViewerCaptionEnterView.java:384` 的 `createLinear(48, 48, ...)`）。
 */
@Composable
internal fun FullscreenVideoActionBar(
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(vertical = MaodouDesign.Spacing.compact),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TextButton(
            onClick = onSave,
            modifier = Modifier
                .testTag(FULLSCREEN_VIDEO_SAVE_BUTTON_TAG)
                .heightIn(min = MaodouDesign.Size.minTouchTarget),
        ) {
            Text(stringResource(R.string.media_save), color = Color.White)
        }
    }
}

internal const val FULLSCREEN_SAVE_BUTTON_TAG = "fullscreenSaveButton"
internal const val FULLSCREEN_SHARE_BUTTON_TAG = "fullscreenShareButton"
internal const val FULLSCREEN_VIDEO_SAVE_BUTTON_TAG = "fullscreenVideoSaveButton"
