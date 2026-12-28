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
    onClearError: () -> Unit = {},
    onTogglePause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMarkViewed: (String) -> Unit,
    onAddStory: () -> Unit,
    onManageCloseFriends: () -> Unit = {},
    onOpenViewers: () -> Unit = {},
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
    var voiceRetryTick by remember(story.id, story.voiceUrl) { mutableIntStateOf(0) }
    var voiceLoadState by remember(story.id, story.voiceUrl, voiceRetryTick) {
        mutableStateOf(initialStoryVoiceLoadState(story.hasVoice))
    }
    var resolvedVoiceFile by remember(story.id, story.voiceUrl, voiceRetryTick) {
        mutableStateOf<File?>(null)
    }
    val latestResolveVoiceFile by rememberUpdatedState(resolveVoiceFile)
    var videoRetryTick by remember(story.id, story.videoUrl) { mutableIntStateOf(0) }
    var videoLoadState by remember(story.id, story.videoUrl, videoRetryTick) {
        mutableStateOf(initialStoryVideoLoadState(story.hasVideo))
    }
    var resolvedVideoFile by remember(story.id, story.videoUrl, videoRetryTick) {
        mutableStateOf<File?>(null)
    }
    val latestResolveVideoFile by rememberUpdatedState(resolveVideoFile)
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
                )
            ) {
                onNext()
            }
        },
    )
    val currentTimeMs = remember(story.id) { nowMsProvider() }
    val isImageLoading = story.hasImage && imageLoadState == StoryImageLoadState.LOADING
    val isVoiceLoading = story.hasVoice && voiceLoadState == StoryVoiceLoadState.LOADING
    val isVideoLoading = story.hasVideo && videoLoadState == StoryVideoLoadState.LOADING
    val effectivePaused = isPaused || showPrivacyMenu || showDeleteConfirm || isViewersOpen

    LaunchedEffect(story.id) {
        onMarkViewed(story.id)
    }

    LaunchedEffect(story.id, story.voiceUrl, voiceRetryTick) {
        voicePlayer.release()
        val voiceUrl = story.voiceUrl
        if (!story.hasVoice || voiceUrl.isNullOrBlank()) {
            resolvedVoiceFile = null
            voiceLoadState = StoryVoiceLoadState.READY
            return@LaunchedEffect
        }
        voiceLoadState = StoryVoiceLoadState.LOADING
        resolvedVoiceFile = null
        val loader = latestResolveVoiceFile
        if (loader == null) {
            voiceLoadState = StoryVoiceLoadState.ERROR
            return@LaunchedEffect
        }
        val result = loader(voiceUrl)
        val file = result.getOrNull()
        if (file == null || !file.isFile) {
            voiceLoadState = StoryVoiceLoadState.ERROR
            return@LaunchedEffect
        }
        resolvedVoiceFile = file
        voiceLoadState = StoryVoiceLoadState.READY
        voicePlayer.load(
            filePath = file.absolutePath,
            durationHintMs = story.mediaDurationMs ?: 0L,
            autoPlay = !effectivePaused,
        )
    }

    LaunchedEffect(effectivePaused, voiceLoadState, resolvedVoiceFile) {
        if (!story.hasVoice || voiceLoadState != StoryVoiceLoadState.READY || resolvedVoiceFile == null) {
            return@LaunchedEffect
        }
        if (effectivePaused) {
            voicePlayer.pause()
        } else if (voicePlayer.status == StoryVoicePlaybackStatus.PAUSED) {
            voicePlayer.resume()
        }
    }

    LaunchedEffect(voicePlayer.isError, story.hasVoice) {
        if (story.hasVoice && voicePlayer.isError) {
            voiceLoadState = StoryVoiceLoadState.ERROR
        }
    }

    LaunchedEffect(story.id, story.videoUrl, videoRetryTick) {
        videoPlayer.release()
        val videoUrl = story.videoUrl
        if (!story.hasVideo || videoUrl.isNullOrBlank()) {
            resolvedVideoFile = null
            videoLoadState = StoryVideoLoadState.READY
            return@LaunchedEffect
        }
        videoLoadState = StoryVideoLoadState.LOADING
        resolvedVideoFile = null
        val loader = latestResolveVideoFile
        if (loader == null) {
            videoLoadState = StoryVideoLoadState.ERROR
            return@LaunchedEffect
        }
        val file = loader(videoUrl).getOrNull()
        if (file == null || !file.isFile) {
            videoLoadState = StoryVideoLoadState.ERROR
            return@LaunchedEffect
        }
        resolvedVideoFile = file
        videoLoadState = StoryVideoLoadState.READY
    }

    LaunchedEffect(effectivePaused, videoLoadState, resolvedVideoFile) {
        if (!story.hasVideo || videoLoadState != StoryVideoLoadState.READY || resolvedVideoFile == null) {
            return@LaunchedEffect
        }
        if (effectivePaused) {
            videoPlayer.pause()
        } else if (videoPlayer.status == StoryVideoPlaybackStatus.PAUSED) {
            videoPlayer.resume()
        }
    }

    LaunchedEffect(videoPlayer.isError, story.hasVideo) {
        if (story.hasVideo && videoPlayer.isError) {
            videoLoadState = StoryVideoLoadState.ERROR
        }
    }

    LaunchedEffect(
        story.id,
        story.hasVoice,
        story.hasVideo,
        isPaused,
        showPrivacyMenu,
        showDeleteConfirm,
        isViewersOpen,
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
        story.hasVideo -> if (videoLoadState == StoryVideoLoadState.READY) videoPlayer.progressFraction else 0f
        story.hasVoice -> if (voiceLoadState == StoryVoiceLoadState.READY) voicePlayer.progressFraction else 0f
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
            if (story.hasVideo && videoLoadState == StoryVideoLoadState.READY) {
                resolvedVideoFile?.let { file ->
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
                showPrivacyMenu = showPrivacyMenu,
                onTogglePause = onTogglePause,
                onAddStory = onAddStory,
                onShowPrivacyMenuChange = { expanded -> showPrivacyMenu = expanded },
                onClearError = onClearError,
                onChangePrivacy = onChangePrivacy,
                onManageCloseFriends = onManageCloseFriends,
                onRequestDelete = { showDeleteConfirm = true },
                onDismiss = onDismiss,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            StoryViewerCenterContent(
                story = story,
                imageLoadState = imageLoadState,
                onRetryImage = { imageRetryTick += 1 },
                voiceLoadState = voiceLoadState,
                isVoicePlaying = voicePlayer.isPlaying,
                voicePositionMs = voicePlayer.positionMs,
                voiceDurationMs = if (voicePlayer.durationMs > 0L) voicePlayer.durationMs else (story.mediaDurationMs ?: 0L),
                voiceProgress = voicePlayer.progressFraction,
                onToggleVoicePlayPause = {
                    voicePlayer.togglePlayPause(
                        fallbackPath = resolvedVoiceFile?.absolutePath,
                        durationHintMs = story.mediaDurationMs ?: 0L,
                    )
                },
                onRetryVoice = { voiceRetryTick += 1 },
                videoLoadState = videoLoadState,
                isVideoMuted = videoPlayer.isMuted,
                onToggleVideoMute = videoPlayer::toggleMute,
                onRetryVideo = { videoRetryTick += 1 },
            )
            StoryViewerFooter(
                story = story,
                isMine = ring.isMine,
                isBusy = isBusy,
                error = error,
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
