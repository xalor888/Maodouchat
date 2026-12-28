package com.maodouchat.ui.screen.stories

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.messaging.VoiceMessageDuration
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.StoryVoiceCache
import com.maodouchat.util.VoiceRecorder
import kotlinx.coroutines.delay
import java.io.File

private const val VOICE_RECORD_TICK_MS = 100L

@Composable
internal fun StoryVoiceComposerButton(
    hasImage: Boolean,
    hasVoice: Boolean,
    isRecording: Boolean,
    isPublishing: Boolean,
    onStartRecording: () -> Unit,
    onRemoveVoice: () -> Unit,
    onPermissionDenied: () -> Unit,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onStartRecording()
        } else {
            onPermissionDenied()
        }
    }
    if (!isRecording) {
        TextButton(
            enabled = !isPublishing && !hasImage,
            onClick = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    onStartRecording()
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            modifier = Modifier.testTag("storyComposerVoiceButton"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
            Text(
                stringResource(
                    if (hasVoice) R.string.story_rerecord_voice else R.string.story_add_voice,
                ),
            )
        }
    }
    if (hasVoice && !isRecording) {
        TextButton(
            enabled = !isPublishing,
            onClick = onRemoveVoice,
            modifier = Modifier.testTag("storyComposerRemoveVoice"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
            Text(stringResource(R.string.story_remove_voice))
        }
    }
}

@Composable
internal fun StoryVoiceComposerControls(
    voicePath: String?,
    voiceDurationMs: Long?,
    isRecording: Boolean,
    isPublishing: Boolean,
    onRecordingStateChange: (Boolean) -> Unit,
    onVoiceRecorded: (String, Long) -> Unit,
    onVoiceError: (StoryValidationError) -> Unit,
    onClearError: () -> Unit,
) {
    val context = LocalContext.current
    val recorder = remember(context) { VoiceRecorder(context) }
    val previewPlayer = rememberStoryVoicePlayer()
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var amplitude by remember { mutableFloatStateOf(0f) }

    val finishRecording: () -> Unit = {
        val recorded = recorder.stopRecording()
        onRecordingStateChange(false)
        elapsedMs = 0L
        amplitude = 0f
        if (recorded == null) {
            onVoiceError(StoryValidationError.VOICE_RECORDING_FAILED)
        } else {
            val (path, rawDurationMs) = recorded
            val sizeBytes = runCatching { File(path).length() }.getOrDefault(0L)
            when {
                rawDurationMs < StoryPolicy.MIN_VOICE_DURATION_MS -> {
                    StoryVoiceCache.deleteTempRecording(context, path)
                    onVoiceError(StoryValidationError.VOICE_TOO_SHORT)
                }
                sizeBytes !in 1L..StoryPolicy.MAX_VOICE_BYTES.toLong() -> {
                    StoryVoiceCache.deleteTempRecording(context, path)
                    onVoiceError(StoryValidationError.INVALID_VOICE)
                }
                else -> {
                    onClearError()
                    onVoiceRecorded(path, rawDurationMs.coerceAtMost(StoryPolicy.MAX_VOICE_DURATION_MS))
                }
            }
        }
    }

    DisposableEffect(recorder) {
        onDispose {
            if (recorder.isRecording) {
                recorder.cancelRecording()
            }
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            previewPlayer.release()
            val started = runCatching {
                recorder.startRecording()
            }.isSuccess
            if (!started) {
                onRecordingStateChange(false)
                onVoiceError(StoryValidationError.VOICE_RECORDING_FAILED)
                return@LaunchedEffect
            }
            while (recorder.isRecording) {
                val currentElapsed = recorder.elapsedMs()
                elapsedMs = currentElapsed.coerceAtMost(StoryPolicy.MAX_VOICE_DURATION_MS)
                amplitude = recorder.amplitude()
                if (currentElapsed >= StoryPolicy.MAX_VOICE_DURATION_MS) {
                    finishRecording()
                    break
                }
                delay(VOICE_RECORD_TICK_MS)
            }
        } else if (recorder.isRecording) {
            recorder.cancelRecording()
            elapsedMs = 0L
            amplitude = 0f
        }
    }

    LaunchedEffect(voicePath) {
        if (voicePath.isNullOrBlank()) {
            previewPlayer.release()
        }
    }

    if (isRecording) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.card),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("storyComposerVoiceRecording"),
        ) {
            Column(
                modifier = Modifier.padding(MaodouDesign.Spacing.sm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .size(MaodouDesign.Spacing.sm)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                    Text(
                        text = stringResource(
                            R.string.story_voice_recording,
                            VoiceMessageDuration.formatDuration(elapsedMs),
                            VoiceMessageDuration.formatDuration(StoryPolicy.MAX_VOICE_DURATION_MS),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            recorder.cancelRecording()
                            onRecordingStateChange(false)
                            elapsedMs = 0L
                            amplitude = 0f
                        },
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    TextButton(onClick = finishRecording) {
                        Icon(
                            imageVector = Icons.Outlined.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                        )
                        Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                        Text(stringResource(R.string.story_voice_stop))
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                LinearProgressIndicator(
                    progress = { amplitude.coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MaodouDesign.Story.progressHeight)
                        .clip(CircleShape),
                )
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    } else if (!voicePath.isNullOrBlank() && voiceDurationMs != null && voiceDurationMs > 0L) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.card),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("storyComposerVoicePreview"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs),
            ) {
                IconButton(
                    enabled = !isPublishing,
                    onClick = {
                        previewPlayer.togglePlayPause(
                            fallbackPath = voicePath,
                            durationHintMs = voiceDurationMs,
                        )
                    },
                    modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                ) {
                    Icon(
                        imageVector = if (previewPlayer.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = stringResource(
                            if (previewPlayer.isPlaying) R.string.story_voice_pause_cd else R.string.story_voice_play_cd,
                        ),
                    )
                }
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.story_voice_badge,
                            VoiceMessageDuration.formatDuration(voiceDurationMs),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                    LinearProgressIndicator(
                        progress = { previewPlayer.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(MaodouDesign.Story.progressHeight)
                            .clip(CircleShape),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    }
}
