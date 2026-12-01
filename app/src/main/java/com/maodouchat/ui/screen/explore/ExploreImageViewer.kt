package com.maodouchat.ui.screen.explore

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maodouchat.R
import com.maodouchat.core.model.ExploreFeedPolicy
import com.maodouchat.data.repository.MediaDownloadNetworkRepository
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.component.ZoomableAsyncImage
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.util.MediaExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
internal fun ExploreImageGalleryDialog(
    imageUrls: List<String>,
    selectedIndex: Int,
    onIndexChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val index = ExploreFeedPolicy.clampImageIndex(selectedIndex, imageUrls.size)
    val imageUrl = imageUrls.getOrNull(index) ?: return
    val viewerContext = LocalContext.current
    val saveScope = rememberCoroutineScope()
    var savingImage by remember { mutableStateOf(false) }
    var sharingImage by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.95f))) {
            ZoomableAsyncImage(
                model = OwnerScopedImageKeys.request(context = viewerContext, data = imageUrl),
                contentDescription = stringResource(R.string.explore_fullscreen_image),
                modifier = Modifier.fillMaxSize()
            )
            if (imageUrls.size > 1) {
                Text(
                    text = stringResource(R.string.explore_image_index, index + 1, imageUrls.size),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = MaodouDesign.Spacing.sectionGap)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight)
                )
                if (index > 0) {
                    IconButton(
                        onClick = { onIndexChange(index - 1) },
                        modifier = Modifier.align(Alignment.CenterStart).padding(MaodouDesign.Spacing.sm)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.explore_image_prev), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.controlDense))
                    }
                }
                if (index < imageUrls.lastIndex) {
                    IconButton(
                        onClick = { onIndexChange(index + 1) },
                        modifier = Modifier.align(Alignment.CenterEnd).padding(MaodouDesign.Spacing.sm)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.explore_image_next), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.controlDense))
                    }
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(MaodouDesign.Spacing.lg)) {
                Icon(Icons.Outlined.Close, stringResource(R.string.explore_close), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconWide))
            }
            IconButton(
                onClick = {
                    if (savingImage) return@IconButton
                    savingImage = true
                    saveScope.launch {
                        try {
                            val token = CurrentSession.snapshot().token.orEmpty()
                            if (token.isBlank()) {
                                Toast.makeText(viewerContext, R.string.explore_save_failed, Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val file = File(viewerContext.cacheDir, "post_${System.currentTimeMillis()}.jpg")
                            MediaDownloadNetworkRepository().downloadPostImage(token, imageUrl, file).fold(
                                onSuccess = {
                                    val saved = MediaExport.saveToGallery(viewerContext, Uri.fromFile(file).toString(), "image/jpeg", "maodouchat-post-${System.currentTimeMillis()}.jpg")
                                    Toast.makeText(viewerContext, if (saved) R.string.explore_saved_to_gallery else R.string.explore_save_failed, Toast.LENGTH_SHORT).show()
                                },
                                onFailure = { Toast.makeText(viewerContext, R.string.explore_save_failed, Toast.LENGTH_SHORT).show() }
                            )
                        } finally { savingImage = false }
                    }
                },
                modifier = Modifier.align(Alignment.TopStart).padding(MaodouDesign.Spacing.lg)
            ) {
                if (savingImage) MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconMedium), strokeWidth = MaodouDesign.Spacing.xxs, color = Color.White, sweep = 360f)
                else Icon(Icons.Outlined.Download, stringResource(R.string.explore_save_image), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconWide))
            }
            IconButton(
                onClick = {
                    if (sharingImage) return@IconButton
                    sharingImage = true
                    saveScope.launch {
                        try {
                            val token = CurrentSession.snapshot().token.orEmpty()
                            if (token.isBlank()) return@launch
                            val file = File(viewerContext.cacheDir, "post_share_${System.currentTimeMillis()}.jpg")
                            MediaDownloadNetworkRepository().downloadPostImage(token, imageUrl, file).fold(
                                onSuccess = {
                                    val shared = MediaExport.share(viewerContext, Uri.fromFile(file).toString(), "image/jpeg", viewerContext.getString(R.string.chat_share))
                                    if (!shared) Toast.makeText(viewerContext, R.string.explore_save_failed, Toast.LENGTH_SHORT).show()
                                },
                                onFailure = { Toast.makeText(viewerContext, R.string.explore_save_failed, Toast.LENGTH_SHORT).show() }
                            )
                        } finally { sharingImage = false }
                    }
                },
                modifier = Modifier.align(Alignment.TopStart).padding(start = MaodouDesign.Spacing.lg, top = MaodouDesign.Size.imageViewerActionOffset)
            ) {
                if (sharingImage) MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconMedium), strokeWidth = MaodouDesign.Spacing.xxs, color = Color.White, sweep = 360f)
                else Icon(Icons.Outlined.Share, stringResource(R.string.chat_share), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconWide))
            }
        }
    }
}

internal suspend fun pasteClipboardPostImage(context: Context, onAdded: (Uri) -> Unit) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = runCatching { cm.primaryClip }.getOrNull()
    val item = clip?.takeIf { it.itemCount > 0 }?.let { runCatching { it.getItemAt(0) }.getOrNull() }
    val directUri = item?.uri?.takeIf { uri ->
        runCatching { context.contentResolver.getType(uri)?.startsWith("image/") == true }.getOrDefault(false)
    }
    if (directUri != null) {
        onAdded(directUri)
        return
    }
    if (item != null) {
        val pasted = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = item.uri?.let { uri ->
                    context.contentResolver.openInputStream(uri)?.use { stream -> BitmapFactory.decodeStream(stream) }
                } ?: return@runCatching null
                val dir = File(context.cacheDir, "attachment-sources").apply { mkdirs() }
                val file = File(dir, "explore_paste_${System.currentTimeMillis()}.png")
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                bmp.recycle()
                Uri.fromFile(file)
            }.getOrNull()
        }
        if (pasted != null) {
            onAdded(pasted)
            return
        }
    }
    Toast.makeText(context, context.getString(R.string.explore_clipboard_no_image), Toast.LENGTH_SHORT).show()
}
