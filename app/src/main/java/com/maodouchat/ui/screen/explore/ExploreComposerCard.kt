package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「发现」发布卡片簇（从 ExploreComposerCards.kt 按簇拆出）。
 *
 * 两个声明：`ComposerCard`（完整发布卡片）+ `VisibilitySelector`（可见范围选择器）。
 * 纯搬移，不改判断。
 */

@Composable
internal fun ComposerCard(
    text: String,
    imageDrafts: List<PostImageDraft>,
    visibilityOptions: List<VisibilityOption>,
    selectedVisibility: String,
    isPublishing: Boolean,
    canPublish: Boolean,
    visibilityReady: Boolean = true,
    onTextChange: (String) -> Unit,
    onPickImages: () -> Unit,
    // 1.158：从剪贴板粘贴图片
    onPasteImages: () -> Unit,
    onRemoveImage: (String) -> Unit,
    // 1.211：重试失败的上传图片
    onRetryImage: (String) -> Unit = {},
    onVisibilitySelected: (String) -> Unit,
    // 1.202：清空发布框
    onClear: () -> Unit = {},
    onPublish: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = MaodouDesign.DesignShapes.card) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
            if (text.isNotBlank() || imageDrafts.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    MaodouButton(onClick = onClear, style = MaodouButtonStyle.Text) {
                        Text(stringResource(R.string.explore_composer_clear), color = LocalChatPalette.current.textSecondary, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            // 1.207：点击已选图片预览大图
            var previewDraftUri by remember { mutableStateOf<String?>(null) }
            if (previewDraftUri != null) {
                androidx.compose.ui.window.Dialog(
                    onDismissRequest = { previewDraftUri = null },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.95f))
                            .clickable { previewDraftUri = null },
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = OwnerScopedImageKeys.request(
                                context = androidx.compose.ui.platform.LocalContext.current,
                                data = previewDraftUri,
                            ),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(MaodouDesign.Spacing.lg)
                        )
                    }
                }
            }
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= 2000) onTextChange(it) },
                placeholder = { Text(stringResource(R.string.explore_share_placeholder)) },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MaodouDesign.Radius.card),
                supportingText = {
                    Text(
                        "${text.length}/2000",
                        color = if (text.length > 1800) Error else LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            )
            VisibilitySelector(
                options = visibilityOptions,
                selectedVisibility = selectedVisibility,
                onVisibilitySelected = onVisibilitySelected
            )
            if (imageDrafts.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    imageDrafts.forEachIndexed { index, draft ->
        Box(modifier = Modifier.size(MaodouDesign.Size.composerAvatar)) {
                            AsyncImage(
                                model = OwnerScopedImageKeys.request(
                                    context = androidx.compose.ui.platform.LocalContext.current,
                                    data = draft.uri,
                                ),
                                contentDescription = stringResource(R.string.explore_selected_image),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                                    .background(MaterialTheme.colorScheme.surface)
                                    // 1.207：点击预览大图
                                    .then(if (!draft.isUploading) Modifier.clickable { previewDraftUri = draft.uri.toString() } else Modifier)
                            )
                            if (draft.isUploading || draft.errorMessage != null) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(MaodouDesign.Radius.md)).background(Color.Black.copy(alpha = 0.42f))
                                ) {
                                    if (draft.isUploading) {
                                        MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconAction), strokeWidth = MaodouDesign.Spacing.xxs, color = Color.White, sweep = 360f)
                                    } else {
                                        // 1.211：上传失败 → 点击重试
                                        IconButton(onClick = { onRetryImage(draft.id) }, modifier = Modifier.size(MaodouDesign.Size.iconWide)) {
                                            Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.explore_retry_upload), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                                        }
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onRemoveImage(draft.id) },
                                modifier = Modifier.align(Alignment.TopEnd).size(MaodouDesign.Size.iconWide).background(Color.Black.copy(alpha = 0.45f), CircleShape)
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.explore_remove), tint = Color.White, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                            }
                        }
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
            ) {
                AssistChip(
                    onClick = onPickImages,
                    enabled = imageDrafts.size < 9 && !isPublishing,
                    label = { Text(stringResource(R.string.explore_add_images, imageDrafts.size)) },
                    leadingIcon = { Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense)) }
                )
                // 1.158：从剪贴板粘贴图片
                AssistChip(
                    onClick = onPasteImages,
                    enabled = imageDrafts.size < 9 && !isPublishing,
                    label = { Text(stringResource(R.string.explore_paste_images)) },
                    leadingIcon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense)) }
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MaodouButton(onClick = onPublish, enabled = canPublish, style = MaodouButtonStyle.Filled) {
                    if (isPublishing) MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Spacing.xxs, color = Color.White, sweep = 360f)
                    else Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                    Spacer(Modifier.width(MaodouDesign.Spacing.tight))
                    Text(stringResource(R.string.explore_publish))
                }
            }
            if (!visibilityReady && !isPublishing) {
                Text(
                    stringResource(R.string.explore_visibility_load_failed),
                    style = MaterialTheme.typography.labelSmall,
                    color = Error
                )
            }
        }
    }
}

@Composable
private fun VisibilitySelector(
    options: List<VisibilityOption>,
    selectedVisibility: String,
    onVisibilitySelected: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
        Text(stringResource(R.string.explore_visibility_title), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            options.forEach { option ->
                MaodouChip(
                    label = visibilityOptionLabel(option.value),
                    selected = selectedVisibility == option.value,
                    onClick = { onVisibilitySelected(option.value) }
                )
            }
        }
    }
}
