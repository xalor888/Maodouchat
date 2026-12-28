package com.maodouchat.ui.screen.stories

import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy

internal const val STORY_TICK_MS = 50L

internal enum class StoryImageLoadState {
    LOADING,
    READY,
    ERROR,
}

internal enum class StoryVoiceLoadState {
    LOADING,
    READY,
    ERROR,
}

internal enum class StoryVideoLoadState {
    LOADING,
    READY,
    ERROR,
}

internal sealed interface StoryExpiryLabel {
    data object Expired : StoryExpiryLabel
    data class Hours(val value: Int) : StoryExpiryLabel
    data class Minutes(val value: Int) : StoryExpiryLabel
}

internal fun initialStoryImageLoadState(hasImage: Boolean): StoryImageLoadState =
    if (hasImage) StoryImageLoadState.LOADING else StoryImageLoadState.READY

internal fun initialStoryVoiceLoadState(hasVoice: Boolean): StoryVoiceLoadState =
    if (hasVoice) StoryVoiceLoadState.LOADING else StoryVoiceLoadState.READY

internal fun initialStoryVideoLoadState(hasVideo: Boolean): StoryVideoLoadState =
    if (hasVideo) StoryVideoLoadState.LOADING else StoryVideoLoadState.READY

internal fun shouldAutoAdvanceStory(
    enableAutoAdvance: Boolean,
    isPaused: Boolean,
    showPrivacyMenu: Boolean,
    showDeleteConfirm: Boolean,
    isViewersOpen: Boolean,
    isImageLoading: Boolean,
    isVoiceLoading: Boolean = false,
    isVideoLoading: Boolean = false,
): Boolean = enableAutoAdvance &&
    !isPaused &&
    !showPrivacyMenu &&
    !showDeleteConfirm &&
    !isViewersOpen &&
    !isImageLoading &&
    !isVoiceLoading &&
    !isVideoLoading

internal fun storyProgressFillFraction(
    segmentIndex: Int,
    activeStoryIndex: Int,
    currentProgress: Float,
): Float = when {
    segmentIndex < activeStoryIndex -> 1f
    segmentIndex == activeStoryIndex -> currentProgress
    else -> 0f
}

internal fun resolveStoryExpiryLabel(
    story: Story,
    currentTimeMs: Long,
): StoryExpiryLabel {
    if (StoryPolicy.isExpired(story, currentTimeMs)) {
        return StoryExpiryLabel.Expired
    }
    val remainingMinutes = StoryPolicy.remainingMinutesCeil(story, currentTimeMs)
    if (remainingMinutes >= 60) {
        return StoryExpiryLabel.Hours(StoryPolicy.remainingHoursCeil(story, currentTimeMs))
    }
    return StoryExpiryLabel.Minutes(remainingMinutes)
}

internal fun formatStoryMetaLabel(
    expiryLabel: String,
    privacyLabel: String,
    viewCountLabel: String?,
): String = buildString {
    append(expiryLabel)
    append(" · ")
    append(privacyLabel)
    if (viewCountLabel != null) {
        append(" · ")
        append(viewCountLabel)
    }
}

internal fun formatStoryViewersPillLabel(
    viewCountLabel: String,
    reactionCountLabel: String?,
): String = buildString {
    append(viewCountLabel)
    if (reactionCountLabel != null) {
        append(" · ")
        append(reactionCountLabel)
    }
}
