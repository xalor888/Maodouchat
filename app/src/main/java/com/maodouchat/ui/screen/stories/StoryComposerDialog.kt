package com.maodouchat.ui.screen.stories

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.messaging.VoiceMessageDuration
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVideoDraftException
import com.maodouchat.util.StoryVoiceCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryComposerDialog(
    error: StoryValidationError?,
    isPublishing: Boolean = false,
    closeFriendsCount: Int = 0,
    initialImageUri: String? = null,
    initialVoicePath: String? = null,
    initialVoiceDurationMs: Long? = null,
    initialVideoUri: String? = null,
    initialVideoDurationMs: Long? = null,
    onManageCloseFriends: () -> Unit = {},
    onClearError: () -> Unit,
    onVoiceDraftError: (StoryValidationError) -> Unit = {},
    onVideoDraftError: (StoryValidationError) -> Unit = {},
    onPublish: (
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUri: String?,
    ) -> Unit,
    onPublishVoice: (
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        voicePath: String,
        voiceDurationMs: Long,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onPublishVideo: (
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        videoUri: String,
        videoDurationMs: Long,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val composerScope = rememberCoroutineScope()
    var draftText by rememberSaveable { mutableStateOf("") }
    var draftCaption by rememberSaveable { mutableStateOf("") }
    var selectedImageUri by rememberSaveable(initialImageUri) { mutableStateOf(initialImageUri) }
    var selectedVoicePath by rememberSaveable(initialVoicePath) { mutableStateOf(initialVoicePath) }
    var selectedVoiceDurationMs by rememberSaveable(initialVoiceDurationMs) { mutableStateOf(initialVoiceDurationMs) }
    var selectedVideoUri by rememberSaveable(initialVideoUri) { mutableStateOf(initialVideoUri) }
    var selectedVideoDurationMs by rememberSaveable(initialVideoDurationMs) { mutableStateOf(initialVideoDurationMs) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var selectedPresetId by rememberSaveable { mutableStateOf(StoryBackgroundPreset.OCEAN.id) }
    var selectedPrivacyName by rememberSaveable { mutableStateOf(StoryPrivacy.CONTACTS.name) }
    var selectedTtlHours by rememberSaveable { mutableIntStateOf(StoryPolicy.DEFAULT_TTL_HOURS) }
    val hasImage = !selectedImageUri.isNullOrBlank()
    val hasVoice = !selectedVoicePath.isNullOrBlank() && (selectedVoiceDurationMs ?: 0L) > 0L
    val hasVideo = !selectedVideoUri.isNullOrBlank() && (selectedVideoDurationMs ?: 0L) > 0L
    val hasMedia = hasImage || hasVoice || hasVideo
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            if (!selectedVoicePath.isNullOrBlank()) {
                StoryVoiceCache.deleteTempRecording(context, selectedVoicePath)
                selectedVoicePath = null
                selectedVoiceDurationMs = null
            }
            selectedVideoUri = null
            selectedVideoDurationMs = null
            selectedImageUri = uri.toString()
            if (error != null) onClearError()
        }
    }
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            composerScope.launch {
                val inspectResult = withContext(Dispatchers.IO) {
                    StoryVideoCache.inspectUri(context, uri)
                }
                inspectResult.onSuccess { meta ->
                    if (!selectedVoicePath.isNullOrBlank()) {
                        StoryVoiceCache.deleteTempRecording(context, selectedVoicePath)
                        selectedVoicePath = null
                        selectedVoiceDurationMs = null
                    }
                    selectedImageUri = null
                    selectedVideoUri = uri.toString()
                    selectedVideoDurationMs = meta.durationMs
                    if (error != null) onClearError()
                }.onFailure { failure ->
                    val draftError = (failure as? StoryVideoDraftException)?.error
                        ?: StoryValidationError.INVALID_VIDEO
                    onVideoDraftError(draftError)
                }
            }
        }
    }
    val dismissWithCleanup: () -> Unit = {
        if (!isPublishing) {
            isRecordingVoice = false
            StoryVoiceCache.deleteTempRecording(context, selectedVoicePath)
            selectedVoicePath = null
            selectedVoiceDurationMs = null
            selectedVideoUri = null
            selectedVideoDurationMs = null
            onDismiss()
        }
    }
    val selectedPrivacy = StoryPrivacy.entries.firstOrNull { it.name == selectedPrivacyName }
        ?: StoryPrivacy.CONTACTS
    val previewBrush = remember(selectedPresetId) { storyBackgroundBrush(selectedPresetId) }

    val errorMessage = error?.let { storyErrorMessage(it) }

    Dialog(
        onDismissRequest = dismissWithCleanup,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.dialog),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xl),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(MaodouDesign.Spacing.lg),
            ) {
                Text(
                    text = stringResource(R.string.story_composer_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Text(
                    text = stringResource(R.string.story_synced_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (hasImage || hasVideo) {
                                Modifier.height(MaodouDesign.Story.previewMinHeight)
                            } else {
                                Modifier.heightIn(min = MaodouDesign.Story.previewMinHeight)
                            },
                        )
                        .clip(RoundedCornerShape(MaodouDesign.Radius.card))
                        .background(previewBrush)
                ) {
                    if (hasVideo) {
                        val model = remember(context, selectedVideoUri) {
                            OwnerScopedImageKeys.request(
                                context = context,
                                data = selectedVideoUri,
                                crossfade = false,
                                sizeWidth = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                                sizeHeight = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                            )
                        }
                        AsyncImage(
                            model = model,
                            contentDescription = stringResource(R.string.story_video_preview_cd),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .matchParentSize()
                                .testTag("storyComposerVideoPreview"),
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Color.Black.copy(alpha = 0.28f)),
                        )
                    } else if (hasImage) {
                        val model = remember(context, selectedImageUri) {
                            OwnerScopedImageKeys.request(
                                context = context,
                                data = selectedImageUri,
                                crossfade = false,
                                sizeWidth = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                                sizeHeight = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                            )
                        }
                        AsyncImage(
                            model = model,
                            contentDescription = stringResource(R.string.story_image_preview_cd),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .matchParentSize()
                                .testTag("storyComposerImagePreview"),
                        )
                        if (draftText.isNotBlank() || draftCaption.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(Color.Black.copy(alpha = 0.28f)),
                            )
                        }
                    }
                    if (!hasMedia || hasVoice || hasVideo || draftText.isNotBlank() || draftCaption.isNotBlank()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(MaodouDesign.Spacing.lg),
                        ) {
                            if (hasVideo) {
                                StoryVideoBadge(durationMs = selectedVideoDurationMs ?: 0L)
                                if (draftText.isNotBlank() || draftCaption.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                                }
                            }
                            if (hasVoice) {
                                val durationMs = selectedVoiceDurationMs ?: 0L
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
                                if (draftText.isNotBlank() || draftCaption.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                                }
                            }
                            if ((!hasImage && !hasVideo) || draftText.isNotBlank()) {
                                if (!hasVoice || draftText.isNotBlank()) {
                                    Text(
                                        text = draftText.ifBlank { stringResource(R.string.story_text_hint) },
                                        style = MaterialTheme.typography.titleLarge,
                                        color = Color.White.copy(alpha = if (draftText.isBlank()) 0.72f else 1f),
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            if (draftCaption.isNotBlank()) {
                                if (!hasMedia || draftText.isNotBlank()) {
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
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    TextButton(
                        enabled = !isPublishing && !hasVoice && !hasVideo && !isRecordingVoice,
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Image,
                            contentDescription = null,
                            modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                        )
                        Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                        Text(
                            stringResource(
                                if (hasImage) R.string.story_change_image else R.string.story_add_image,
                            ),
                        )
                    }
                    if (hasImage) {
                        TextButton(
                            enabled = !isPublishing,
                            onClick = {
                                selectedImageUri = null
                                if (error != null) onClearError()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = null,
                                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                            )
                            Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                            Text(
                                stringResource(R.string.story_remove_image),
                            )
                        }
                    }
                    StoryVoiceComposerButton(
                        hasImage = hasImage || hasVideo,
                        hasVoice = hasVoice,
                        isRecording = isRecordingVoice,
                        isPublishing = isPublishing,
                        onStartRecording = {
                            isRecordingVoice = true
                            if (error != null) onClearError()
                        },
                        onRemoveVoice = {
                            StoryVoiceCache.deleteTempRecording(context, selectedVoicePath)
                            selectedVoicePath = null
                            selectedVoiceDurationMs = null
                            if (error != null) onClearError()
                        },
                        onPermissionDenied = {
                            onVoiceDraftError(StoryValidationError.MIC_PERMISSION_DENIED)
                        },
                    )
                    StoryVideoComposerButtons(
                        hasImage = hasImage,
                        hasVoice = hasVoice,
                        hasVideo = hasVideo,
                        isRecordingVoice = isRecordingVoice,
                        isPublishing = isPublishing,
                        onPickVideo = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                            )
                        },
                        onRemoveVideo = {
                            selectedVideoUri = null
                            selectedVideoDurationMs = null
                            if (error != null) onClearError()
                        },
                    )
                }
                StoryVoiceComposerControls(
                    voicePath = selectedVoicePath,
                    voiceDurationMs = selectedVoiceDurationMs,
                    isRecording = isRecordingVoice,
                    isPublishing = isPublishing,
                    onRecordingStateChange = { recording -> isRecordingVoice = recording },
                    onVoiceRecorded = { path, durationMs ->
                        val previous = selectedVoicePath
                        if (!previous.isNullOrBlank() && previous != path) {
                            StoryVoiceCache.deleteTempRecording(context, previous)
                        }
                        selectedVoicePath = path
                        selectedVoiceDurationMs = durationMs
                    },
                    onVoiceError = onVoiceDraftError,
                    onClearError = onClearError,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { next ->
                        draftText = next
                        if (error != null) onClearError()
                    },
                    label = {
                        Text(
                            stringResource(
                                if (hasMedia) R.string.story_text_optional_label else R.string.story_text_label,
                            ),
                        )
                    },
                    placeholder = { Text(stringResource(R.string.story_text_hint)) },
                    supportingText = {
                        Text(
                            stringResource(
                                R.string.story_char_counter,
                                draftText.length,
                                StoryPolicy.MAX_TEXT_LENGTH,
                            ),
                        )
                    },
                    isError = error == StoryValidationError.BLANK_TEXT || error == StoryValidationError.TEXT_TOO_LONG,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                OutlinedTextField(
                    value = draftCaption,
                    onValueChange = { next ->
                        draftCaption = next
                        if (error != null) onClearError()
                    },
                    label = { Text(stringResource(R.string.story_caption_label)) },
                    placeholder = { Text(stringResource(R.string.story_caption_hint)) },
                    supportingText = {
                        Text(
                            stringResource(
                                R.string.story_char_counter,
                                draftCaption.length,
                                StoryPolicy.MAX_CAPTION_LENGTH,
                            ),
                        )
                    },
                    isError = error == StoryValidationError.CAPTION_TOO_LONG,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!hasImage && !hasVideo) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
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
                                    .clickable(role = Role.RadioButton) {
                                        selectedPresetId = preset.id
                                    },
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
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Text(
                    text = stringResource(R.string.story_privacy_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    StoryPrivacy.entries.forEach { privacy ->
                        FilterChip(
                            selected = privacy == selectedPrivacy,
                            onClick = { selectedPrivacyName = privacy.name },
                            label = { Text(storyPrivacyLabel(privacy)) },
                        )
                    }
                }
                if (selectedPrivacy == StoryPrivacy.CLOSE_FRIENDS) {
                    TextButton(
                        enabled = !isPublishing,
                        onClick = onManageCloseFriends,
                    ) {
                        Text(
                            if (closeFriendsCount > 0) {
                                pluralStringResource(
                                    R.plurals.story_manage_close_friends_count,
                                    closeFriendsCount,
                                    closeFriendsCount,
                                )
                            } else {
                                stringResource(R.string.story_manage_close_friends)
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Text(
                    text = stringResource(R.string.story_expiry_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    StoryPolicy.TTL_HOUR_PRESETS.forEach { hours ->
                        FilterChip(
                            selected = hours == selectedTtlHours,
                            onClick = { selectedTtlHours = hours },
                            label = {
                                Text(pluralStringResource(R.plurals.story_ttl_hours, hours, hours))
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(enabled = !isPublishing, onClick = dismissWithCleanup) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    TextButton(
                        enabled = !isPublishing && !isRecordingVoice,
                        onClick = {
                            val videoUri = selectedVideoUri
                            val videoDurationMs = selectedVideoDurationMs
                            val voicePath = selectedVoicePath
                            val voiceDurationMs = selectedVoiceDurationMs
                            if (!videoUri.isNullOrBlank() && videoDurationMs != null && videoDurationMs > 0L) {
                                onPublishVideo(
                                    draftText,
                                    draftCaption,
                                    selectedPresetId,
                                    selectedPrivacy,
                                    selectedTtlHours,
                                    videoUri,
                                    videoDurationMs,
                                )
                            } else if (!voicePath.isNullOrBlank() && voiceDurationMs != null && voiceDurationMs > 0L) {
                                onPublishVoice(
                                    draftText,
                                    draftCaption,
                                    selectedPresetId,
                                    selectedPrivacy,
                                    selectedTtlHours,
                                    voicePath,
                                    voiceDurationMs,
                                )
                            } else {
                                onPublish(
                                    draftText,
                                    draftCaption,
                                    selectedPresetId,
                                    selectedPrivacy,
                                    selectedTtlHours,
                                    selectedImageUri,
                                )
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (isPublishing) R.string.story_publishing else R.string.story_publish,
                            ),
                        )
                    }
                }
            }
        }
    }
}
