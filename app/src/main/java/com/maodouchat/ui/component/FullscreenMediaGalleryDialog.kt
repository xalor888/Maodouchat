package com.maodouchat.ui.component

import android.media.MediaPlayer
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.MediaExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun FullscreenMediaGalleryDialog(
    initialMessage: Message,
    mediaMessages: List<Message>,
    senderNameFor: (String) -> String,
    isSecretChat: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val galleryItems = remember(mediaMessages, initialMessage.id) {
        val eligible = mediaMessages.filter {
            (it.type == MessageType.IMAGE || it.type == MessageType.GIF || it.type == MessageType.VIDEO) &&
                !it.parsedMeta().viewOnce
        }
        if (eligible.any { it.id == initialMessage.id }) eligible else listOf(initialMessage)
    }
    val initialIndex = remember(galleryItems, initialMessage.id) {
        galleryItems.indexOfFirst { it.id == initialMessage.id }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialIndex, pageCount = { galleryItems.size })
    val currentMsg = galleryItems.getOrElse(pagerState.currentPage) { initialMessage }
    val currentMeta = currentMsg.parsedMeta()
    val currentRawContent = currentMsg.parsedContent()
    val currentMime = currentMeta.fileMimeType ?: when (currentMsg.type) {
        MessageType.GIF -> "image/gif"
        MessageType.VIDEO -> "video/mp4"
        else -> "image/jpeg"
    }
    val currentName = currentMeta.fileName?.takeIf { it.isNotBlank() } ?: when (currentMsg.type) {
        MessageType.VIDEO -> "maodou_video_${currentMsg.timestamp}.mp4"
        MessageType.GIF -> "maodou_gif_${currentMsg.timestamp}.gif"
        else -> "maodou_image_${currentMsg.timestamp}.jpg"
    }

    val secretExportBlocked = stringResource(R.string.secret_chat_media_export_blocked)
    val savedToast = stringResource(R.string.media_export_saved)
    val saveFailedToast = stringResource(R.string.media_export_save_failed)
    val shareTitle = stringResource(R.string.common_share)
    val shareFailedToast = stringResource(R.string.media_export_share_failed)

    val watermarkPayload = rememberSecretPageWatermarkPayload(
        isSecretChat = isSecretChat,
        userId = com.maodouchat.session.CurrentSession.ownerUserId(),
        chatId = currentMsg.chatId,
        deviceHint = com.maodouchat.watermark.DeviceHint.androidId(context),
    )
    val imageSecretPayload = remember(isSecretChat, currentMsg.chatId) {
        if (isSecretChat) {
            com.maodouchat.core.model.FrequencyWatermark.buildPayload(
                com.maodouchat.session.CurrentSession.ownerUserId(),
                currentMsg.chatId,
                com.maodouchat.watermark.DeviceHint.androidId(context),
            )
        } else {
            null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = if (isSecretChat) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        SecretDialogWindowPrivacy(isSecretChat = isSecretChat)
        val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .secretPageBlindWatermark(watermarkPayload),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = galleryItems[page]
                if (item.type == MessageType.VIDEO) {
                    FullscreenVideoPage(
                        videoUri = item.parsedContent(),
                        isActivePage = page == pagerState.currentPage,
                    )
                } else {
                    ZoomableAsyncImage(
                        model = item.parsedContent(),
                        contentDescription = item.parsedMeta().fileName ?: item.type.name,
                        modifier = Modifier.fillMaxSize(),
                        onSingleTap = onDismiss,
                        secretPayload = imageSecretPayload,
                    )
                }
            }

            // Floating translucent header bar
            Surface(
                color = Color.Black.copy(alpha = 0.56f),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.sm),
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_close),
                            tint = Color.White,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = senderNameFor(currentMsg.senderId).ifBlank { currentName },
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                        )
                        Text(
                            text = ChatDateDisplay.formatChatDateTime(currentMsg.timestamp, locale),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                    if (galleryItems.size > 1) {
                        Surface(
                            color = Color.White.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(MaodouDesign.Radius.control),
                        ) {
                            Text(
                                text = stringResource(R.string.media_gallery_counter, pagerState.currentPage + 1, galleryItems.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.xs),
                            )
                        }
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                    }
                    if (!currentMeta.viewOnce) {
                        IconButton(onClick = {
                            if (isSecretChat) {
                                Toast.makeText(context, secretExportBlocked, Toast.LENGTH_SHORT).show()
                                return@IconButton
                            }
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    MediaExport.saveToGallery(
                                        context = context,
                                        rawUri = currentRawContent,
                                        mimeType = currentMime,
                                        displayName = currentName,
                                    )
                                }
                                Toast.makeText(context, if (ok) savedToast else saveFailedToast, Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = stringResource(R.string.common_save),
                                tint = Color.White,
                            )
                        }
                        IconButton(onClick = {
                            if (isSecretChat) {
                                Toast.makeText(context, secretExportBlocked, Toast.LENGTH_SHORT).show()
                                return@IconButton
                            }
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    MediaExport.share(
                                        context = context,
                                        rawUri = currentRawContent,
                                        mimeType = currentMime,
                                        chooserTitle = shareTitle,
                                    )
                                }
                                if (!ok) {
                                    Toast.makeText(context, shareFailedToast, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = shareTitle,
                                tint = Color.White,
                            )
                        }
                    }
                }
            }

            if (currentMsg.type != MessageType.VIDEO) {
                Text(
                    text = stringResource(R.string.media_viewer_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(MaodouDesign.Radius.card))
                        .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight),
                )
            }
        }
    }
}

@Composable
private fun FullscreenVideoPage(
    videoUri: String,
    isActivePage: Boolean,
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(0) }

    LaunchedEffect(isActivePage) {
        val vv = videoViewRef ?: return@LaunchedEffect
        if (isActivePage && isPlaying) vv.start() else if (!isActivePage && vv.isPlaying) vv.pause()
    }

    LaunchedEffect(isActivePage, isPlaying) {
        while (isActivePage) {
            val vv = videoViewRef
            if (vv != null) {
                runCatching {
                    if (vv.duration > 0) durationMs = vv.duration
                    positionMs = vv.currentPosition
                    isPlaying = vv.isPlaying
                }
            }
            delay(250L)
        }
    }

    DisposableEffect(videoUri) {
        onDispose {
            videoViewRef?.stopPlayback()
            videoViewRef = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    videoViewRef = this
                    setVideoURI(videoUri.toUri())
                    setOnPreparedListener { mp: MediaPlayer ->
                        mp.isLooping = true
                        durationMs = mp.duration.coerceAtLeast(0)
                        if (isActivePage) {
                            start()
                            isPlaying = true
                        }
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.Center),
        )

        Surface(
            color = Color.Black.copy(alpha = 0.56f),
            shape = RoundedCornerShape(MaodouDesign.Radius.pill),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sectionGap)
                .fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight),
            ) {
                IconButton(
                    onClick = {
                        val vv = videoViewRef ?: return@IconButton
                        if (vv.isPlaying) {
                            vv.pause()
                            isPlaying = false
                        } else {
                            vv.start()
                            isPlaying = true
                        }
                    },
                    modifier = Modifier
                        .size(MaodouDesign.Size.avatarMedium)
                        .background(Color.White.copy(alpha = 0.16f), CircleShape),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.message_pause else R.string.message_play),
                        tint = Color.White,
                    )
                }
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Slider(
                    value = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { ratio ->
                        val target = (durationMs * ratio).toInt().coerceIn(0, durationMs)
                        positionMs = target
                        videoViewRef?.seekTo(target)
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.35f),
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    text = "${formatDurationSec(positionMs)} / ${formatDurationSec(durationMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
    }
}

private fun formatDurationSec(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(Locale.US, totalSec / 60, totalSec % 60)
}
