package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.messaging.VoiceMessageDuration
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryComposerPreviewCard(
    media: StoryComposerMedia,
    draftText: String,
    draftCaption: String,
    previewBrush: Brush,
) {
    val hasVisualMedia = media.hasImage || media.hasVideo
    val hasOverlayText = draftText.isNotBlank() || draftCaption.isNotBlank()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (hasVisualMedia) {
                    Modifier.height(MaodouDesign.Story.previewMinHeight)
                } else {
                    Modifier.heightIn(min = MaodouDesign.Story.previewMinHeight)
                },
            )
            .clip(RoundedCornerShape(MaodouDesign.Radius.card))
            .background(previewBrush),
    ) {
        when (media) {
            is StoryComposerMedia.Video -> {
                StoryComposerMediaPreviewImage(
                    data = media.uri,
                    contentDescription = stringResource(R.string.story_video_preview_cd),
                    tag = "storyComposerVideoPreview",
                    showScrim = true,
                )
            }
            is StoryComposerMedia.Image -> {
                StoryComposerMediaPreviewImage(
                    data = media.uri,
                    contentDescription = stringResource(R.string.story_image_preview_cd),
                    tag = "storyComposerImagePreview",
                    showScrim = hasOverlayText,
                )
            }
            is StoryComposerMedia.Voice,
            StoryComposerMedia.None,
            -> Unit
        }
        if (!media.hasMedia || media.hasVoice || media.hasVideo || hasOverlayText) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(MaodouDesign.Spacing.lg),
            ) {
                when (media) {
                    is StoryComposerMedia.Video -> {
                        StoryVideoBadge(durationMs = media.durationMs)
                        if (hasOverlayText) {
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        }
                    }
                    is StoryComposerMedia.Voice -> {
                        StoryVoiceBadge(durationMs = media.durationMs)
                        if (hasOverlayText) {
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                        }
                    }
                    is StoryComposerMedia.Image,
                    StoryComposerMedia.None,
                    -> Unit
                }
                if ((!hasVisualMedia || draftText.isNotBlank()) && (!media.hasVoice || draftText.isNotBlank())) {
                    Text(
                        text = draftText.ifBlank { stringResource(R.string.story_text_hint) },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White.copy(alpha = if (draftText.isBlank()) 0.72f else 1f),
                        textAlign = TextAlign.Center,
                    )
                }
                if (draftCaption.isNotBlank()) {
                    if (!media.hasMedia || draftText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    }
                    Text(
                        text = draftCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.StoryComposerMediaPreviewImage(
    data: String,
    contentDescription: String,
    tag: String,
    showScrim: Boolean,
) {
    val context = LocalContext.current
    val model = remember(context, data) {
        OwnerScopedImageKeys.request(
            context = context,
            data = data,
            crossfade = false,
            sizeWidth = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
            sizeHeight = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
        )
    }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .matchParentSize()
            .testTag(tag),
    )
    if (showScrim) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = 0.28f)),
        )
    }
}

@Composable
private fun StoryVoiceBadge(durationMs: Long) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.28f),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.md,
                vertical = MaodouDesign.Spacing.xs,
            ),
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = stringResource(R.string.story_voice_preview_cd),
                tint = Color.White,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Text(
                text = stringResource(
                    R.string.story_voice_badge,
                    VoiceMessageDuration.formatDuration(durationMs),
                ),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
            )
        }
    }
}

@Composable
internal fun StoryComposerMediaToolbar(
    media: StoryComposerMedia,
    isRecordingVoice: Boolean,
    isPublishing: Boolean,
    onPickImage: () -> Unit,
    onRemoveImage: () -> Unit,
    onStartVoiceRecording: () -> Unit,
    onRemoveVoice: () -> Unit,
    onMicPermissionDenied: () -> Unit,
    onPickVideo: () -> Unit,
    onRemoveVideo: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        TextButton(
            enabled = !isPublishing && !media.hasVoice && !media.hasVideo && !isRecordingVoice,
            onClick = onPickImage,
        ) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
            Text(
                stringResource(
                    if (media.hasImage) R.string.story_change_image else R.string.story_add_image,
                ),
            )
        }
        if (media.hasImage) {
            TextButton(
                enabled = !isPublishing,
                onClick = onRemoveImage,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                )
                Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                Text(stringResource(R.string.story_remove_image))
            }
        }
        StoryVoiceComposerButton(
            hasImage = media.hasImage || media.hasVideo,
            hasVoice = media.hasVoice,
            isRecording = isRecordingVoice,
            isPublishing = isPublishing,
            onStartRecording = onStartVoiceRecording,
            onRemoveVoice = onRemoveVoice,
            onPermissionDenied = onMicPermissionDenied,
        )
        StoryVideoComposerButtons(
            hasImage = media.hasImage,
            hasVoice = media.hasVoice,
            hasVideo = media.hasVideo,
            isRecordingVoice = isRecordingVoice,
            isPublishing = isPublishing,
            onPickVideo = onPickVideo,
            onRemoveVideo = onRemoveVideo,
        )
    }
}

@Composable
internal fun StoryComposerBackgroundPicker(
    selectedPresetId: String,
    onSelectPreset: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.story_background_label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
    Row(
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        StoryBackgroundPreset.entries.forEach { preset ->
            val isSelected = preset.id == selectedPresetId
            val presetLabel = storyBackgroundLabel(preset)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(MaodouDesign.Story.swatchSize)
                    .clip(CircleShape)
                    .background(storyBackgroundBrush(preset.id))
                    .border(
                        width = MaodouDesign.Story.ringStroke,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = CircleShape,
                    )
                    .semantics {
                        contentDescription = presetLabel
                        selected = isSelected
                    }
                    .clickable(role = Role.RadioButton) { onSelectPreset(preset.id) },
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <Option> StoryComposerChipSection(
    title: String,
    options: List<Option>,
    selectedOption: Option,
    label: @Composable (Option) -> String,
    onSelect: (Option) -> Unit,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selectedOption,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
            )
        }
    }
}

@Composable
internal fun StoryComposerFooter(
    isPublishing: Boolean,
    isRecordingVoice: Boolean,
    onCancel: () -> Unit,
    onPublish: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.End,
        modifier = Modifier.fillMaxWidth(),
    ) {
        TextButton(enabled = !isPublishing, onClick = onCancel) {
            Text(stringResource(R.string.common_cancel))
        }
        TextButton(
            enabled = !isPublishing && !isRecordingVoice,
            onClick = onPublish,
        ) {
            Text(
                stringResource(
                    if (isPublishing) R.string.story_publishing else R.string.story_publish,
                ),
            )
        }
    }
}
