package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryValidationError
import kotlinx.coroutines.delay
import java.io.File

@Composable
internal fun StoryViewerDialog(
    ring: StoryRing,
    story: Story,
    storyIndex: Int,
    isPaused: Boolean,
    error: StoryValidationError? = null,
    isBusy: Boolean = false,
    isViewersOpen: Boolean = false,
    isReportOpen: Boolean = false,
    isReporting: Boolean = false,
    reportSubmitted: Boolean = false,
    onClearError: () -> Unit = {},
    onTogglePause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMarkViewed: (String) -> Unit,
    onAddStory: () -> Unit,
    onManageCloseFriends: () -> Unit = {},
    onOpenViewers: () -> Unit = {},
    onRequestReport: () -> Unit = {},
    onReact: (String?) -> Unit = {},
    onChangePrivacy: (StoryPrivacy) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    resolveVoiceFile: (suspend (String) -> Result<File>)? = null,
    resolveVideoFile: (suspend (String) -> Result<File>)? = null,
    nowMsProvider: () -> Long = System::currentTimeMillis,
    enableAutoAdvance: Boolean = true,
) {
    var elapsedMs by remember(story.id) { mutableLongStateOf(0L) }
    var showPrivacyMenu by remember(story.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(story.id) { mutableStateOf(false) }
    var imageRetryTick by remember(story.id, story.imageUrl) { mutableIntStateOf(0) }
    var imageLoadState by remember(story.id, story.imageUrl, imageRetryTick) {
        mutableStateOf(initialStoryImageLoadState(story.hasImage))
    }
    val voicePlayer = rememberStoryVoicePlayer(
        onCompleted = {
            if (
                shouldAutoAdvanceStory(
                    enableAutoAdvance = enableAutoAdvance,
                    isPaused = isPaused,
                    showPrivacyMenu = showPrivacyMenu,
                    showDeleteConfirm = showDeleteConfirm,
                    isViewersOpen = isViewersOpen,
                    isImageLoading = false,
                    isVoiceLoading = false,
                    isReportOpen = isReportOpen,
                )
            ) {
                onNext()
            }
        },
    )
    val videoPlayer = rememberStoryVideoPlayer(
        onCompleted = {
            if (
                shouldAutoAdvanceStory(
                    enableAutoAdvance = enableAutoAdvance,
                    isPaused = isPaused,
                    showPrivacyMenu = showPrivacyMenu,
                    showDeleteConfirm = showDeleteConfirm,
                    isViewersOpen = isViewersOpen,
                    isImageLoading = false,
                    isVoiceLoading = false,
                    isVideoLoading = false,
                    isReportOpen = isReportOpen,
                )
            ) {
                onNext()
            }
        },
    )
    val currentTimeMs = remember(story.id) { nowMsProvider() }
    val effectivePaused = isPaused || showPrivacyMenu || showDeleteConfirm || isViewersOpen || isReportOpen
    val latestEffectivePaused by rememberUpdatedState(effectivePaused)
    val voiceAsset = rememberStoryMediaAsset(
        storyId = story.id,
        hasMedia = story.hasVoice,
        mediaUrl = story.voiceUrl,
        resolver = resolveVoiceFile,
        initialState = ::initialStoryVoiceLoadState,
        loadingState = StoryVoiceLoadState.LOADING,
        readyState = StoryVoiceLoadState.READY,
        errorState = StoryVoiceLoadState.ERROR,
        effectivePaused = effectivePaused,
        isPlayerPaused = voicePlayer.status == StoryVoicePlaybackStatus.PAUSED,
        playerHasError = voicePlayer.isError,
        onReset = voicePlayer::release,
        onReady = { file ->
            voicePlayer.load(
                filePath = file.absolutePath,
                durationHintMs = story.mediaDurationMs ?: 0L,
                autoPlay = !latestEffectivePaused,
            )
        },
        onPause = voicePlayer::pause,
        onResume = voicePlayer::resume,
    )
    val videoAsset = rememberStoryMediaAsset(
        storyId = story.id,
        hasMedia = story.hasVideo,
        mediaUrl = story.videoUrl,
        resolver = resolveVideoFile,
        initialState = ::initialStoryVideoLoadState,
        loadingState = StoryVideoLoadState.LOADING,
        readyState = StoryVideoLoadState.READY,
        errorState = StoryVideoLoadState.ERROR,
        effectivePaused = effectivePaused,
        isPlayerPaused = videoPlayer.status == StoryVideoPlaybackStatus.PAUSED,
        playerHasError = videoPlayer.isError,
        onReset = videoPlayer::release,
        onPause = videoPlayer::pause,
        onResume = videoPlayer::resume,
    )
    val isImageLoading = story.hasImage && imageLoadState == StoryImageLoadState.LOADING
    val isVoiceLoading = story.hasVoice && voiceAsset.loadState == StoryVoiceLoadState.LOADING
    val isVideoLoading = story.hasVideo && videoAsset.loadState == StoryVideoLoadState.LOADING

    LaunchedEffect(story.id) {
        onMarkViewed(story.id)
    }

    LaunchedEffect(
        story.id,
        story.hasVoice,
        story.hasVideo,
        isPaused,
        showPrivacyMenu,
        showDeleteConfirm,
        isViewersOpen,
        isReportOpen,
        isImageLoading,
        isVoiceLoading,
        isVideoLoading,
        enableAutoAdvance,
    ) {
        if (story.hasVoice || story.hasVideo) return@LaunchedEffect
        if (
            !shouldAutoAdvanceStory(
                enableAutoAdvance = enableAutoAdvance,
                isPaused = isPaused,
                showPrivacyMenu = showPrivacyMenu,
                showDeleteConfirm = showDeleteConfirm,
                isViewersOpen = isViewersOpen,
                isImageLoading = isImageLoading,
                isVoiceLoading = isVoiceLoading,
                isVideoLoading = isVideoLoading,
                isReportOpen = isReportOpen,
            )
        ) {
            return@LaunchedEffect
        }
        while (elapsedMs < StoryPolicy.AUTO_ADVANCE_DURATION_MS) {
            delay(STORY_TICK_MS)
            elapsedMs += STORY_TICK_MS
        }
        onNext()
    }

    val currentProgress = when {
        story.hasVideo -> if (videoAsset.loadState == StoryVideoLoadState.READY) videoPlayer.progressFraction else 0f
        story.hasVoice -> if (voiceAsset.loadState == StoryVoiceLoadState.READY) voicePlayer.progressFraction else 0f
        else -> StoryPolicy.progressFraction(elapsedMs)
    }
    val backgroundBrush = remember(story.backgroundPresetId) {
        storyBackgroundBrush(story.backgroundPresetId)
    }
    val expiryLabel = when (val resolved = resolveStoryExpiryLabel(story, currentTimeMs)) {
        StoryExpiryLabel.Expired -> stringResource(R.string.story_expired)
        is StoryExpiryLabel.Hours -> pluralStringResource(
            R.plurals.story_expires_in_hours,
            resolved.value,
            resolved.value,
        )
        is StoryExpiryLabel.Minutes -> pluralStringResource(
            R.plurals.story_expires_in_minutes,
            resolved.value,
            resolved.value,
        )
    }
    val ownViewCount = story.viewCount
    val viewCountLabel = if (ring.isMine && ownViewCount != null) {
        pluralStringResource(R.plurals.story_view_count, ownViewCount, ownViewCount)
    } else {
        null
    }
    val metaLabel = formatStoryMetaLabel(
        expiryLabel = expiryLabel,
        privacyLabel = storyPrivacyLabel(story.privacy),
        viewCountLabel = viewCountLabel,
    )
    val prevDescription = stringResource(R.string.story_prev_cd)
    val nextDescription = stringResource(R.string.story_next_cd)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val darkMediaBackdrop = story.hasImage || story.hasVideo
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (darkMediaBackdrop) Color.Black else Color.Transparent)
                .then(if (darkMediaBackdrop) Modifier else Modifier.background(backgroundBrush))
                .safeDrawingPadding(),
        ) {
            if (story.hasVideo && videoAsset.loadState == StoryVideoLoadState.READY) {
                videoAsset.file?.let { file ->
                    StoryViewerVideoBackdrop(
                        videoFile = file,
                        durationHintMs = story.mediaDurationMs ?: 0L,
                        autoPlay = !effectivePaused,
                        controller = videoPlayer,
                    )
                }
            } else if (story.hasImage) {
                StoryViewerImageBackdrop(
                    imageUrl = story.imageUrl,
                    imageRetryTick = imageRetryTick,
                    onImageLoadStateChange = { nextState -> imageLoadState = nextState },
                )
            }
            StoryViewerTapZones(
                prevDescription = prevDescription,
                nextDescription = nextDescription,
                onPrevious = onPrevious,
                onNext = onNext,
            )
            StoryViewerHeader(
                ring = ring,
                storyIndex = storyIndex,
                currentProgress = currentProgress,
                metaLabel = metaLabel,
                isPaused = isPaused,
                isBusy = isBusy,
                isReporting = isReporting,
                showPrivacyMenu = showPrivacyMenu,
                onTogglePause = onTogglePause,
                onAddStory = onAddStory,
                onShowPrivacyMenuChange = { expanded -> showPrivacyMenu = expanded },
                onClearError = onClearError,
                onChangePrivacy = onChangePrivacy,
                onManageCloseFriends = onManageCloseFriends,
                onRequestDelete = { showDeleteConfirm = true },
                onRequestReport = onRequestReport,
                onDismiss = onDismiss,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            StoryViewerCenterContent(
                story = story,
                imageLoadState = imageLoadState,
                onRetryImage = { imageRetryTick += 1 },
                voiceLoadState = voiceAsset.loadState,
                isVoicePlaying = voicePlayer.isPlaying,
                voicePositionMs = voicePlayer.positionMs,
                voiceDurationMs = if (voicePlayer.durationMs > 0L) voicePlayer.durationMs else (story.mediaDurationMs ?: 0L),
                voiceProgress = voicePlayer.progressFraction,
                onToggleVoicePlayPause = {
                    voicePlayer.togglePlayPause(
                        fallbackPath = voiceAsset.file?.absolutePath,
                        durationHintMs = story.mediaDurationMs ?: 0L,
                    )
                },
                onRetryVoice = voiceAsset.retry,
                videoLoadState = videoAsset.loadState,
                isVideoMuted = videoPlayer.isMuted,
                onToggleVideoMute = videoPlayer::toggleMute,
                onRetryVideo = videoAsset.retry,
            )
            StoryViewerFooter(
                story = story,
                isMine = ring.isMine,
                isBusy = isBusy,
                error = error,
                reportSubmitted = reportSubmitted,
                onOpenViewers = onOpenViewers,
                onClearError = onClearError,
                onReact = onReact,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showDeleteConfirm) {
        StoryDeleteConfirmDialog(
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}
