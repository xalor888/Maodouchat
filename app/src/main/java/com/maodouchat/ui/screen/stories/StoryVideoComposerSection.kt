package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.messaging.VoiceMessageDuration
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryVideoComposerButtons(
    hasImage: Boolean,
    hasVoice: Boolean,
    hasVideo: Boolean,
    isRecordingVoice: Boolean,
    isPublishing: Boolean,
    onPickVideo: () -> Unit,
    onRemoveVideo: () -> Unit,
) {
    TextButton(
        enabled = !isPublishing && !hasImage && !hasVoice && !isRecordingVoice,
        onClick = onPickVideo,
        modifier = Modifier.testTag("storyComposerVideoButton"),
    ) {
        Icon(
            imageVector = Icons.Outlined.Videocam,
            contentDescription = null,
            modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
        )
        Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
        Text(
            stringResource(
                if (hasVideo) R.string.story_change_video else R.string.story_add_video,
            ),
        )
    }
    if (hasVideo) {
        TextButton(
            enabled = !isPublishing,
            onClick = onRemoveVideo,
            modifier = Modifier.testTag("storyComposerRemoveVideo"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
            Text(stringResource(R.string.story_remove_video))
        }
    }
}

@Composable
internal fun StoryVideoBadge(
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.45f),
        modifier = modifier.testTag("storyComposerVideoBadge"),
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
                imageVector = Icons.Outlined.Videocam,
                contentDescription = stringResource(R.string.story_video_preview_cd),
                tint = Color.White,
                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
            )
            Text(
                text = stringResource(
                    R.string.story_video_badge,
                    VoiceMessageDuration.formatDuration(durationMs.coerceAtLeast(0L)),
                ),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
            )
        }
    }
}
