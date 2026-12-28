package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryStoreData
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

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

internal data class StoryViewerSelection(
    val rings: List<StoryRing>,
    val activeRingIndex: Int,
    val activeStoryIndex: Int,
)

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
    isReportOpen: Boolean = false,
): Boolean = enableAutoAdvance &&
    !isPaused &&
    !showPrivacyMenu &&
    !showDeleteConfirm &&
    !isViewersOpen &&
    !isReportOpen &&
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

internal fun replaceStoryInRings(
    rings: List<StoryRing>,
    updatedStory: Story,
    viewedStoryIds: Set<String>,
): List<StoryRing> = rings.map { ring ->
    if (ring.stories.none { it.id == updatedStory.id }) {
        ring
    } else {
        val updatedStories = ring.stories.map { if (it.id == updatedStory.id) updatedStory else it }
        ring.copy(
            stories = updatedStories,
            hasUnseen = updatedStories.any { it.id !in viewedStoryIds },
            latestCreatedAtMs = updatedStories.last().createdAtMs,
        )
    }
}

internal fun reconcileStoryRings(
    rings: List<StoryRing>,
    activeRingIndex: Int,
    activeStoryIndex: Int,
    latestData: StoryStoreData,
    viewerId: String,
): StoryViewerSelection? {
    val currentOpenStoryId = rings.getOrNull(activeRingIndex)?.stories?.getOrNull(activeStoryIndex)?.id
        ?: return null
    val storiesById = latestData.stories.associateBy { it.id }
    val updatedRings = rings.mapNotNull { ring ->
        val refreshedStories = ring.stories.mapNotNull { storiesById[it.id] }
        if (refreshedStories.isEmpty()) {
            null
        } else {
            val latest = refreshedStories.last()
            ring.copy(
                authorName = latest.authorName,
                authorAvatar = latest.authorAvatar,
                isMine = ring.authorId == viewerId,
                stories = refreshedStories,
                hasUnseen = refreshedStories.any { it.id !in latestData.viewedStoryIds },
                latestCreatedAtMs = latest.createdAtMs,
            )
        }
    }
    return resolveViewerSelectionAfterUpdate(
        previousRings = rings,
        updatedRings = updatedRings,
        currentOpenStoryId = currentOpenStoryId,
        preferredRingIndex = activeRingIndex,
        preferredStoryIndex = activeStoryIndex,
    )
}

internal fun removeStoryFromRings(
    rings: List<StoryRing>,
    storyId: String,
    activeRingIndex: Int,
    activeStoryIndex: Int,
    viewedStoryIds: Set<String>,
    preferredRingIndex: Int = activeRingIndex,
): StoryViewerSelection? {
    val currentOpenStoryId = rings.getOrNull(activeRingIndex)?.stories?.getOrNull(activeStoryIndex)?.id
    val updatedRings = rings.mapNotNull { ring ->
        val remainingStories = ring.stories.filterNot { it.id == storyId }
        when {
            remainingStories.isEmpty() -> null
            remainingStories.size == ring.stories.size -> ring
            else -> ring.copy(
                stories = remainingStories,
                hasUnseen = remainingStories.any { it.id !in viewedStoryIds },
                latestCreatedAtMs = remainingStories.last().createdAtMs,
            )
        }
    }
    return resolveViewerSelectionAfterUpdate(
        previousRings = rings,
        updatedRings = updatedRings,
        currentOpenStoryId = currentOpenStoryId,
        preferredRingIndex = preferredRingIndex,
        preferredStoryIndex = activeStoryIndex,
    )
}

private fun resolveViewerSelectionAfterUpdate(
    previousRings: List<StoryRing>,
    updatedRings: List<StoryRing>,
    currentOpenStoryId: String?,
    preferredRingIndex: Int,
    preferredStoryIndex: Int,
): StoryViewerSelection? {
    if (updatedRings.isEmpty()) return null
    if (currentOpenStoryId != null) {
        val keptRingIndex = updatedRings.indexOfFirst { ring ->
            ring.stories.any { it.id == currentOpenStoryId }
        }
        if (keptRingIndex >= 0) {
            val keptStoryIndex = updatedRings[keptRingIndex].stories
                .indexOfFirst { it.id == currentOpenStoryId }
                .coerceAtLeast(0)
            return StoryViewerSelection(
                rings = updatedRings,
                activeRingIndex = keptRingIndex,
                activeStoryIndex = keptStoryIndex,
            )
        }
    }
    val safeRingIndex = preferredRingIndex.coerceIn(0, updatedRings.lastIndex)
    val safeStories = updatedRings[safeRingIndex].stories
    val safeStoryIndex = if (updatedRings.size == previousRings.size) {
        preferredStoryIndex.coerceIn(0, safeStories.lastIndex)
    } else {
        0
    }
    return StoryViewerSelection(
        rings = updatedRings,
        activeRingIndex = safeRingIndex,
        activeStoryIndex = safeStoryIndex,
    )
}

internal suspend fun resolveStoryMediaFile(
    mediaUrl: String,
    loader: (suspend (String) -> Result<File>)?,
): File? {
    if (loader == null) return null
    val result = loader(mediaUrl)
    currentCoroutineContext().ensureActive()
    return result.getOrNull()?.takeIf { it.isFile }
}

internal data class StoryMediaAssetState<LoadState>(
    val loadState: LoadState,
    val file: File?,
    val retry: () -> Unit,
)

@Composable
internal fun <LoadState> rememberStoryMediaAsset(
    storyId: String,
    hasMedia: Boolean,
    mediaUrl: String?,
    resolver: (suspend (String) -> Result<File>)?,
    initialState: (Boolean) -> LoadState,
    loadingState: LoadState,
    readyState: LoadState,
    errorState: LoadState,
    effectivePaused: Boolean,
    isPlayerPaused: Boolean,
    playerHasError: Boolean,
    onReset: () -> Unit,
    onReady: suspend (File) -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
): StoryMediaAssetState<LoadState> {
    var retryTick by remember(storyId, mediaUrl) { mutableIntStateOf(0) }
    var loadState by remember(storyId, mediaUrl, retryTick) {
        mutableStateOf(initialState(hasMedia))
    }
    var resolvedFile by remember(storyId, mediaUrl, retryTick) {
        mutableStateOf<File?>(null)
    }
    val latestResolver by rememberUpdatedState(resolver)
    val latestOnReset by rememberUpdatedState(onReset)
    val latestOnReady by rememberUpdatedState(onReady)
    val latestOnPause by rememberUpdatedState(onPause)
    val latestOnResume by rememberUpdatedState(onResume)

    LaunchedEffect(storyId, hasMedia, mediaUrl, retryTick) {
        latestOnReset()
        if (!hasMedia || mediaUrl.isNullOrBlank()) {
            resolvedFile = null
            loadState = readyState
            return@LaunchedEffect
        }
        loadState = loadingState
        resolvedFile = null
        val file = resolveStoryMediaFile(mediaUrl = mediaUrl, loader = latestResolver)
        if (file == null) {
            loadState = errorState
            return@LaunchedEffect
        }
        resolvedFile = file
        loadState = readyState
        latestOnReady(file)
    }

    LaunchedEffect(storyId, effectivePaused, loadState, resolvedFile) {
        if (!hasMedia || loadState != readyState || resolvedFile == null) {
            return@LaunchedEffect
        }
        if (effectivePaused) {
            latestOnPause()
        } else if (isPlayerPaused) {
            latestOnResume()
        }
    }

    LaunchedEffect(storyId, hasMedia, playerHasError) {
        if (hasMedia && playerHasError) {
            loadState = errorState
        }
    }

    return StoryMediaAssetState(
        loadState = loadState,
        file = resolvedFile,
        retry = { retryTick += 1 },
    )
}
