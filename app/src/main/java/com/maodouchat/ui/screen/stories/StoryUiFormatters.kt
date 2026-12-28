package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError

@Composable
internal fun storyErrorMessage(error: StoryValidationError): String = when (error) {
    StoryValidationError.BLANK_TEXT -> stringResource(R.string.story_error_blank_text)
    StoryValidationError.TEXT_TOO_LONG -> pluralStringResource(
        R.plurals.story_error_text_too_long,
        StoryPolicy.MAX_TEXT_LENGTH,
        StoryPolicy.MAX_TEXT_LENGTH,
    )
    StoryValidationError.CAPTION_TOO_LONG -> pluralStringResource(
        R.plurals.story_error_caption_too_long,
        StoryPolicy.MAX_CAPTION_LENGTH,
        StoryPolicy.MAX_CAPTION_LENGTH,
    )
    StoryValidationError.LIMIT_REACHED -> pluralStringResource(
        R.plurals.story_error_limit_reached,
        StoryPolicy.MAX_STORIES_PER_AUTHOR,
        StoryPolicy.MAX_STORIES_PER_AUTHOR,
    )
    StoryValidationError.INVALID_EXPIRY -> stringResource(R.string.story_error_invalid_expiry)
    StoryValidationError.INVALID_PRIVACY -> stringResource(R.string.story_error_invalid_privacy)
    StoryValidationError.INVALID_IMAGE -> stringResource(R.string.story_error_invalid_image)
    StoryValidationError.IMAGE_CONFLICT -> stringResource(R.string.story_error_image_conflict)
    StoryValidationError.IMAGE_QUOTA_EXCEEDED -> stringResource(R.string.story_error_image_quota_exceeded)
    StoryValidationError.INVALID_VOICE -> stringResource(R.string.story_error_invalid_voice)
    StoryValidationError.VOICE_CONFLICT -> stringResource(R.string.story_error_voice_conflict)
    StoryValidationError.VOICE_QUOTA_EXCEEDED -> stringResource(R.string.story_error_voice_quota_exceeded)
    StoryValidationError.VOICE_TOO_SHORT -> stringResource(R.string.story_error_voice_too_short)
    StoryValidationError.VOICE_TOO_LONG -> stringResource(R.string.story_error_voice_too_long)
    StoryValidationError.MIC_PERMISSION_DENIED -> stringResource(R.string.story_error_mic_permission_denied)
    StoryValidationError.VOICE_RECORDING_FAILED -> stringResource(R.string.story_error_voice_recording_failed)
    StoryValidationError.INVALID_VIDEO -> stringResource(R.string.story_error_invalid_video)
    StoryValidationError.VIDEO_CONFLICT -> stringResource(R.string.story_error_video_conflict)
    StoryValidationError.VIDEO_QUOTA_EXCEEDED -> stringResource(R.string.story_error_video_quota_exceeded)
    StoryValidationError.VIDEO_TOO_SHORT -> stringResource(R.string.story_error_video_too_short)
    StoryValidationError.VIDEO_TOO_LONG -> stringResource(R.string.story_error_video_too_long)
    StoryValidationError.VIDEO_TOO_LARGE -> stringResource(R.string.story_error_video_too_large)
    StoryValidationError.INVALID_REACTION -> stringResource(R.string.story_error_invalid_reaction)
    StoryValidationError.NOT_FOUND -> stringResource(R.string.story_error_not_found)
    StoryValidationError.FORBIDDEN -> stringResource(R.string.story_error_forbidden)
    StoryValidationError.REPORT_DISABLED -> stringResource(R.string.story_error_report_disabled)
    StoryValidationError.REPORT_FAILED -> stringResource(R.string.story_error_report_failed)
    StoryValidationError.RATE_LIMITED -> stringResource(R.string.story_error_rate_limited)
    StoryValidationError.MAINTENANCE -> stringResource(R.string.story_error_maintenance)
    StoryValidationError.NETWORK_ERROR -> stringResource(R.string.story_error_network)
}

internal fun storyBackgroundBrush(presetId: String): Brush {
    val preset = StoryBackgroundPreset.fromId(presetId)
    return Brush.linearGradient(
        colors = listOf(Color(preset.startArgb), Color(preset.endArgb)),
    )
}

@Composable
internal fun storyBackgroundLabel(preset: StoryBackgroundPreset): String = when (preset) {
    StoryBackgroundPreset.OCEAN -> stringResource(R.string.story_bg_ocean)
    StoryBackgroundPreset.SUNSET -> stringResource(R.string.story_bg_sunset)
    StoryBackgroundPreset.FOREST -> stringResource(R.string.story_bg_forest)
    StoryBackgroundPreset.MIDNIGHT -> stringResource(R.string.story_bg_midnight)
    StoryBackgroundPreset.AMBER -> stringResource(R.string.story_bg_amber)
    StoryBackgroundPreset.SLATE -> stringResource(R.string.story_bg_slate)
}

@Composable
internal fun storyPrivacyLabel(privacy: StoryPrivacy): String = when (privacy) {
    StoryPrivacy.EVERYONE -> stringResource(R.string.story_privacy_everyone)
    StoryPrivacy.CONTACTS -> stringResource(R.string.story_privacy_contacts)
    StoryPrivacy.CLOSE_FRIENDS -> stringResource(R.string.story_privacy_close_friends)
    StoryPrivacy.ONLY_ME -> stringResource(R.string.story_privacy_only_me)
}
