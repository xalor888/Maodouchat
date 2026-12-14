@file:Suppress("DEPRECATION")

package com.maodouchat.ui.screen.contacts

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.util.MediaExport
import com.maodouchat.util.QrCodeGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.unit.dp

/**
 * 我的二维码页 — 展示当前用户 Maodouchat 号 + 头像 + 二维码。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyQrCodeScreen(
    onBack: () -> Unit = {},
    onOpenScan: () -> Unit = {},
    viewModel: MyQrCodeViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var navigatingBack by remember { mutableStateOf(false) }

    val shareIdChooserTitle = stringResource(R.string.contacts_share_id_chooser)
    val shareQrChooserTitle = stringResource(R.string.contacts_share_qr_chooser)
    val shareFailedMsg = stringResource(R.string.contacts_share_failed)
    val idCopiedMsg = stringResource(R.string.contacts_id_copied)
    val qrSavedMsg = stringResource(R.string.contacts_qr_saved)
    val qrSaveFailedMsg = stringResource(R.string.contacts_qr_save_failed)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            title = {
                Text(
                    stringResource(R.string.profile_my_qr),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
            },
            navigationIcon = {
                IconButton(
                    onClick = {
                        if (!navigatingBack) {
                            navigatingBack = true
                            onBack()
                        }
                    }
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.common_back),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            actions = {
                IconButton(onClick = { viewModel.reload() }, enabled = !state.isLoading) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.common_refresh),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = onOpenScan) {
                    Icon(
                        Icons.Outlined.QrCodeScanner,
                        contentDescription = stringResource(R.string.contacts_scan),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(MaodouDesign.Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (state.isLoading) {
        Box(modifier = Modifier.fillMaxWidth().height(MaodouDesign.Size.dialogHalfHeight), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                tonalElevation = MaodouDesign.Elevation.card,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sectionGap, vertical = MaodouDesign.Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Avatar(name = state.userName, avatarUrl = state.userAvatar, size = AvatarSize.LG)
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    Text(
                        state.userName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tinyGap))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Text(
                            stringResource(R.string.profile_maodou_id, state.userId),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.userId.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    SensitiveClipboard.copyNonSensitive(
                                        context = context,
                                        label = "maodouchat_id",
                                        text = state.userId,
                                        reason = SensitiveClipboard.NonSensitiveReason.ACCOUNT_ID,
                                    )
                                    Toast.makeText(context, idCopiedMsg, Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)
                            ) {
                                Icon(
                                    Icons.Outlined.ContentCopy,
                                    contentDescription = stringResource(R.string.contacts_copy_id),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(MaodouDesign.Size.iconDense)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sectionGap))

                    val qrBitmap = state.qrBitmap
                    Surface(
                        shape = RoundedCornerShape(MaodouDesign.Radius.lg),
                        color = Color.White,
                        shadowElevation = MaodouDesign.Elevation.card,
                        modifier = Modifier.padding(MaodouDesign.Spacing.tinyGap)
                    ) {
                        Box(modifier = Modifier.padding(MaodouDesign.Spacing.auditContentVertical)) {
                            if (qrBitmap != null && !qrBitmap.isRecycled) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = stringResource(R.string.profile_my_qr),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(MaodouDesign.Size.qrCode)
                                )
                            } else {
                                Box(modifier = Modifier.size(MaodouDesign.Size.qrCode), contentAlignment = Alignment.Center) {
                                    Text(
                                        state.errorMessage ?: stringResource(R.string.contacts_qr_generation_failed),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.rowGutter))
                    Text(
                        stringResource(R.string.contacts_my_qr_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sectionGap))

            val validBitmap = state.qrBitmap?.takeIf { !it.isRecycled }
            Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact), modifier = Modifier.fillMaxWidth()) {
                MaodouButton(
                    onClick = {
                        SensitiveClipboard.copyNonSensitive(
                            context = context,
                            label = "maodouchat_id",
                            text = state.userId,
                            reason = SensitiveClipboard.NonSensitiveReason.ACCOUNT_ID,
                        )
                        Toast.makeText(context, idCopiedMsg, Toast.LENGTH_SHORT).show()
                    },
                    enabled = state.userId.isNotBlank(),
                    style = MaodouButtonStyle.Outlined,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tinyGap))
                    Text(stringResource(R.string.contacts_copy_id))
                }
                MaodouButton(
                    onClick = {
                        val bmp = validBitmap
                        if (bmp != null) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    MediaExport.saveBitmapToGallery(
                                        context,
                                        bmp,
                                        "maodouchat-qr-${state.userId.take(12)}"
                                    )
                                }
                                Toast.makeText(context, if (ok) qrSavedMsg else qrSaveFailedMsg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = validBitmap != null,
                    style = MaodouButtonStyle.Tonal,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(Icons.Outlined.Save, null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tinyGap))
                    Text(stringResource(R.string.contacts_save_qr))
                }
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
            Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact), modifier = Modifier.fillMaxWidth()) {
                MaodouButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, QrCodeGenerator.encodeUserQrPayload(state.userId))
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, shareIdChooserTitle))
                        }.onFailure {
                            Toast.makeText(context, shareFailedMsg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = state.userId.isNotBlank(),
                    style = MaodouButtonStyle.Outlined,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(Icons.Outlined.Share, null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tinyGap))
                    Text(stringResource(R.string.contacts_share_id))
                }
                MaodouButton(
                    onClick = {
                        val bmp = validBitmap
                        if (bmp != null) {
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val cacheDir = File(context.cacheDir, "maodouchat_media").apply { mkdirs() }
                                        val file = File(cacheDir, "maodouchat-qr-${state.userId.take(12)}.png")
                                        FileOutputStream(file).use { out ->
                                            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return@runCatching null
                                        }
                                        FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file
                                        )
                                    }.getOrNull()
                                }
                                if (uri != null) {
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(intent, shareQrChooserTitle))
                                    }.onFailure {
                                        Toast.makeText(context, shareFailedMsg, Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, shareFailedMsg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    enabled = validBitmap != null,
                    style = MaodouButtonStyle.Outlined,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(Icons.Outlined.QrCode, null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tinyGap))
                    Text(stringResource(R.string.contacts_share_qr))
                }
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            MaodouButton(
                onClick = onOpenScan,
                style = MaodouButtonStyle.Filled,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                Text(stringResource(R.string.contacts_scan))
            }

            state.errorMessage?.let { msg ->
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
