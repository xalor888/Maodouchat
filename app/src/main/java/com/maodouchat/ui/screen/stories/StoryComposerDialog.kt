package com.maodouchat.ui.screen.stories

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVideoDraftException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val draftState = rememberStoryComposerDraftState(
        initialImageUri = initialImageUri,
        initialVoicePath = initialVoicePath,
        initialVoiceDurationMs = initialVoiceDurationMs,
        initialVideoUri = initialVideoUri,
        initialVideoDurationMs = initialVideoDurationMs,
    )
    var selectedPresetId by rememberSaveable { mutableStateOf(StoryBackgroundPreset.OCEAN.id) }
    var selectedPrivacyName by rememberSaveable { mutableStateOf(StoryPrivacy.CONTACTS.name) }
    var selectedTtlHours by rememberSaveable { mutableIntStateOf(StoryPolicy.DEFAULT_TTL_HOURS) }
    val currentError by rememberUpdatedState(error)
    val latestOnClearError by rememberUpdatedState(onClearError)
    val latestOnVideoDraftError by rememberUpdatedState(onVideoDraftError)
    val media = draftState.media
    val clearErrorIfPresent: () -> Unit = {
        if (currentError != null) latestOnClearError()
    }
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (draftState.selectImage(uri?.toString())) {
            clearErrorIfPresent()
        }
    }
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val token = draftState.beginVideoSelection()
            composerScope.launch {
                val inspectResult = withContext(Dispatchers.IO) {
                    StoryVideoCache.inspectUri(context, uri)
                }
                inspectResult.onSuccess { meta ->
                    if (draftState.commitVideoSelection(token, uri.toString(), meta.durationMs)) {
                        clearErrorIfPresent()
                    }
                }.onFailure { failure ->
                    if (draftState.isSelectionActive(token)) {
                        val draftError = (failure as? StoryVideoDraftException)?.error
                            ?: StoryValidationError.INVALID_VIDEO
                        latestOnVideoDraftError(draftError)
                    }
                }
            }
        }
    }
    val dismissWithCleanup: () -> Unit = {
        if (draftState.dismiss(isPublishing)) {
            onDismiss()
        }
    }
    val selectedPrivacy = StoryPrivacy.entries.firstOrNull { it.name == selectedPrivacyName }
        ?: StoryPrivacy.CONTACTS
    val previewBrush = remember(selectedPresetId) { storyBackgroundBrush(selectedPresetId) }

    val errorMessage = error?.let { storyErrorMessage(it) }
    val voiceMedia = media as? StoryComposerMedia.Voice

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
                StoryComposerPreviewCard(
                    media = media,
                    draftText = draftText,
                    draftCaption = draftCaption,
                    previewBrush = previewBrush,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                StoryComposerMediaToolbar(
                    media = media,
                    isRecordingVoice = draftState.isRecordingVoice,
                    isPublishing = isPublishing,
                    onPickImage = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemoveImage = {
                        draftState.removeImage()
                        clearErrorIfPresent()
                    },
                    onStartVoiceRecording = {
                        draftState.setRecording(true)
                        clearErrorIfPresent()
                    },
                    onRemoveVoice = {
                        draftState.removeVoice()
                        clearErrorIfPresent()
                    },
                    onMicPermissionDenied = {
                        onVoiceDraftError(StoryValidationError.MIC_PERMISSION_DENIED)
                    },
                    onPickVideo = {
                        videoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                        )
                    },
                    onRemoveVideo = {
                        draftState.removeVideo()
                        clearErrorIfPresent()
                    },
                )
                StoryVoiceComposerControls(
                    voicePath = voiceMedia?.path,
                    voiceDurationMs = voiceMedia?.durationMs,
                    isRecording = draftState.isRecordingVoice,
                    isPublishing = isPublishing,
                    onRecordingStateChange = draftState::setRecording,
                    onVoiceRecorded = { path, durationMs ->
                        draftState.recordVoice(path, durationMs)
                    },
                    onVoiceError = onVoiceDraftError,
                    onClearError = onClearError,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { next ->
                        draftText = next
                        clearErrorIfPresent()
                    },
                    label = {
                        Text(
                            stringResource(
                                if (media.hasMedia) R.string.story_text_optional_label else R.string.story_text_label,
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
                        clearErrorIfPresent()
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
                if (!media.hasImage && !media.hasVideo) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    StoryComposerBackgroundPicker(
                        selectedPresetId = selectedPresetId,
                        onSelectPreset = { selectedPresetId = it },
                    )
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                StoryComposerChipSection(
                    title = stringResource(R.string.story_privacy_label),
                    options = StoryPrivacy.entries,
                    selectedOption = selectedPrivacy,
                    label = { privacy -> storyPrivacyLabel(privacy) },
                    onSelect = { privacy -> selectedPrivacyName = privacy.name },
                )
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
                StoryComposerChipSection(
                    title = stringResource(R.string.story_expiry_label),
                    options = StoryPolicy.TTL_HOUR_PRESETS,
                    selectedOption = selectedTtlHours,
                    label = { hours -> pluralStringResource(R.plurals.story_ttl_hours, hours, hours) },
                    onSelect = { hours -> selectedTtlHours = hours },
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                StoryComposerFooter(
                    isPublishing = isPublishing,
                    isRecordingVoice = draftState.isRecordingVoice,
                    onCancel = dismissWithCleanup,
                    onPublish = {
                        draftState.dispatchPublish(
                            text = draftText,
                            caption = draftCaption,
                            backgroundPresetId = selectedPresetId,
                            privacy = selectedPrivacy,
                            ttlHours = selectedTtlHours,
                            onPublishTextOrImage = onPublish,
                            onPublishVoice = onPublishVoice,
                            onPublishVideo = onPublishVideo,
                        )
                    },
                )
            }
        }
    }
}
