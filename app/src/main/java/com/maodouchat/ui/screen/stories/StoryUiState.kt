package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.api.StoryFeedSnapshot
import com.maodouchat.network.api.mapStoryError
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.AppRuntime
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.StoryPreferences
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVoiceCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal const val STORIES_CHANGED_EVENT_KIND = "stories_changed"

internal class StoryStripController(
    private val persist: (StoryStoreData, Long) -> Unit = { _, _ -> },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val trustServerVisibility: Boolean = false,
) {
    var data by mutableStateOf(StoryStoreData())
    var viewerRings by mutableStateOf<List<StoryRing>>(emptyList())
    var activeRingIndex by mutableStateOf<Int?>(null)
    var activeStoryIndex by mutableIntStateOf(0)
    var isViewerPaused by mutableStateOf(false)
    var showComposer by mutableStateOf(false)
    var composerError by mutableStateOf<StoryValidationError?>(null)
    var viewerError by mutableStateOf<StoryValidationError?>(null)
    var isPublishing by mutableStateOf(false)
    var isMutating by mutableStateOf(false)
    var isSyncing by mutableStateOf(false)
    var serverTimeOffsetMs by mutableLongStateOf(0L)
    var closeFriendIds by mutableStateOf<Set<String>>(emptySet())
    var showCloseFriendsDialog by mutableStateOf(false)
    var availableFriends by mutableStateOf<List<UserDto>>(emptyList())
    var isLoadingCloseFriends by mutableStateOf(false)
    var isSavingCloseFriends by mutableStateOf(false)
    var closeFriendsError by mutableStateOf<StoryValidationError?>(null)
    var showViewersDialog by mutableStateOf(false)
    var viewersStoryId by mutableStateOf<String?>(null)
    var viewersSnapshot by mutableStateOf<StoryViewersSnapshot?>(null)
    var isLoadingViewers by mutableStateOf(false)
    var viewersError by mutableStateOf<StoryValidationError?>(null)
    var viewersRefreshTick by mutableIntStateOf(0)
    var mutationVersion by mutableIntStateOf(0)
        private set

    val isViewerOpen: Boolean
        get() = currentRing != null && currentStory != null

    val currentRing: StoryRing?
        get() = activeRingIndex?.let { index -> viewerRings.getOrNull(index) }

    val currentStory: Story?
        get() = currentRing?.stories?.getOrNull(activeStoryIndex)

    fun effectiveNowMs(): Long = nowMs() + serverTimeOffsetMs

    fun applyLoadedData(loaded: StoryStoreData, expectedVersion: Int) {
        if (mutationVersion != expectedVersion) return
        data = StoryPolicy.normalizeData(loaded, nowMs = effectiveNowMs())
    }

    fun applySyncedFeed(snapshot: StoryFeedSnapshot, expectedVersion: Int, viewerId: String): Boolean {
        if (mutationVersion != expectedVersion) return false
        val localNow = nowMs()
        serverTimeOffsetMs = if (snapshot.serverTimeMs > 0L) snapshot.serverTimeMs - localNow else 0L
        val currentTime = localNow + serverTimeOffsetMs
        val normalized = StoryPolicy.normalizeData(snapshot.data, nowMs = currentTime)
        data = normalized
        persist(normalized, currentTime)
        reconcileOpenViewer(normalized, viewerId)
        val openViewersId = viewersStoryId
        if (showViewersDialog && openViewersId != null) {
            if (normalized.stories.any { it.id == openViewersId }) {
                viewersRefreshTick += 1
            } else {
                closeViewersDialog()
            }
        }
        return true
    }

    fun applyServerCreatedStory(story: Story): Story {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.upsertStory(data, story, viewed = false, nowMs = currentTime)
        mutationVersion += 1
        data = updated
        composerError = null
        showComposer = false
        isPublishing = false
        persist(updated, currentTime)
        return story
    }

    fun applyServerUpdatedStory(story: Story) {
        val currentTime = effectiveNowMs()
        val viewed = if (story.id in data.viewedStoryIds) true else null
        val updated = StoryPolicy.upsertStory(data, story, viewed = viewed, nowMs = currentTime)
        mutationVersion += 1
        data = updated
        viewerError = null
        isMutating = false
        persist(updated, currentTime)
        viewerRings = viewerRings.map { ring ->
            if (ring.authorId != story.authorId) {
                ring
            } else {
                ring.copy(
                    stories = ring.stories.map { if (it.id == story.id) story else it },
                )
            }
        }
    }

    fun applyServerDeletedStory(storyId: String) {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.removeStoryById(data, storyId, nowMs = currentTime)
        mutationVersion += 1
        data = updated
        viewerError = null
        isMutating = false
        persist(updated, currentTime)
        removeStoryFromViewer(storyId, updated.viewedStoryIds)
        if (viewersStoryId == storyId) {
            closeViewersDialog()
        }
    }

    fun applyServerReaction(storyId: String, myReaction: String?) {
        val currentTime = effectiveNowMs()
        val normalizedReaction = StoryPolicy.normalizeReaction(myReaction)
        val existing = data.stories.firstOrNull { it.id == storyId } ?: return
        val updatedStory = existing.copy(myReaction = normalizedReaction)
        val viewed = if (normalizedReaction != null || storyId in data.viewedStoryIds) true else null
        val updated = StoryPolicy.upsertStory(data, updatedStory, viewed = viewed, nowMs = currentTime)
        mutationVersion += 1
        data = updated
        viewerError = null
        isMutating = false
        persist(updated, currentTime)
        viewerRings = viewerRings.map { ring ->
            if (ring.stories.none { it.id == storyId }) {
                ring
            } else {
                ring.copy(
                    stories = ring.stories.map { if (it.id == storyId) updatedStory else it },
                    hasUnseen = ring.stories.any { item ->
                        val nextId = item.id
                        nextId !in updated.viewedStoryIds
                    },
                )
            }
        }
    }

    fun visibleRings(
        viewerId: String,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ): List<StoryRing> = StoryPolicy.buildRings(
        data = data,
        viewerId = viewerId,
        nowMs = effectiveNowMs(),
        contactIds = contactIds,
        closeFriendIds = closeFriendIds,
        trustServerVisibility = trustServerVisibility,
    )

    fun openOwnSlot(
        viewerId: String,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ) {
        val rings = visibleRings(viewerId, contactIds, closeFriendIds)
        val ownIndex = rings.indexOfFirst { it.isMine }
        if (ownIndex >= 0) {
            openRingSnapshot(rings, ownIndex)
        } else {
            openComposer()
        }
    }

    fun openRing(
        ringIndex: Int,
        viewerId: String,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ) {
        val rings = visibleRings(viewerId, contactIds, closeFriendIds)
        if (ringIndex !in rings.indices) return
        openRingSnapshot(rings, ringIndex)
    }

    private fun openRingSnapshot(rings: List<StoryRing>, ringIndex: Int) {
        val targetRing = rings.getOrNull(ringIndex) ?: return
        viewerRings = rings
        activeRingIndex = ringIndex
        activeStoryIndex = StoryPolicy.initialStoryIndex(targetRing, data.viewedStoryIds)
        isViewerPaused = false
    }

    fun closeViewer() {
        activeRingIndex = null
        activeStoryIndex = 0
        viewerRings = emptyList()
        isViewerPaused = false
        viewerError = null
        closeViewersDialog()
    }

    fun togglePause() {
        isViewerPaused = !isViewerPaused
    }

    fun nextStory() {
        val ringIndex = activeRingIndex ?: return
        val step = StoryPolicy.nextStoryStep(viewerRings, ringIndex, activeStoryIndex)
        if (step == null) {
            closeViewer()
            return
        }
        activeRingIndex = step.ringIndex
        activeStoryIndex = step.storyIndex
        isViewerPaused = false
        viewerError = null
        closeViewersDialog()
    }

    fun previousStory() {
        val ringIndex = activeRingIndex ?: return
        val step = StoryPolicy.previousStoryStep(viewerRings, ringIndex, activeStoryIndex) ?: return
        activeRingIndex = step.ringIndex
        activeStoryIndex = step.storyIndex
        isViewerPaused = false
        viewerError = null
        closeViewersDialog()
    }

    fun markViewed(storyId: String): Boolean {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.markViewed(data, storyId, currentTime)
        if (updated == data) return false
        mutationVersion += 1
        data = updated
        persist(updated, currentTime)
        return true
    }

    fun openComposer() {
        composerError = null
        showComposer = true
    }

    fun closeComposer() {
        if (isPublishing) return
        showComposer = false
        composerError = null
    }

    fun clearComposerError() {
        composerError = null
    }

    fun clearViewerError() {
        viewerError = null
    }

    fun openCloseFriendsDialog() {
        closeFriendsError = null
        showCloseFriendsDialog = true
    }

    fun closeCloseFriendsDialog() {
        if (isSavingCloseFriends) return
        showCloseFriendsDialog = false
        closeFriendsError = null
    }

    fun openViewersDialog(storyId: String) {
        if (storyId.isBlank()) return
        if (viewersStoryId != storyId) {
            viewersSnapshot = null
        }
        viewersStoryId = storyId
        viewersError = null
        isLoadingViewers = true
        showViewersDialog = true
        isViewerPaused = true
    }

    fun refreshViewers() {
        if (!showViewersDialog || viewersStoryId.isNullOrBlank()) return
        viewersError = null
        isLoadingViewers = true
        viewersRefreshTick += 1
    }

    fun closeViewersDialog() {
        showViewersDialog = false
        viewersStoryId = null
        viewersSnapshot = null
        isLoadingViewers = false
        viewersError = null
    }

    fun applyLoadedViewers(storyId: String, snapshot: StoryViewersSnapshot) {
        if (!showViewersDialog || viewersStoryId != storyId) return
        viewersSnapshot = snapshot
        isLoadingViewers = false
        viewersError = null
    }

    fun applyViewersError(storyId: String, error: StoryValidationError) {
        if (!showViewersDialog || viewersStoryId != storyId) return
        isLoadingViewers = false
        viewersError = error
    }

    fun publish(
        authorId: String,
        authorName: String,
        authorAvatar: String?,
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        imageUrl: String? = null,
        mediaWidth: Int? = null,
        mediaHeight: Int? = null,
        voiceUrl: String? = null,
        mediaDurationMs: Long? = null,
        videoUrl: String? = null,
    ): Boolean {
        val currentTime = nowMs()
        val result = StoryPolicy.publishStory(
            data = data,
            authorId = authorId,
            authorName = authorName,
            authorAvatar = authorAvatar,
            text = text,
            caption = caption,
            backgroundPresetId = backgroundPresetId,
            privacy = privacy,
            ttlHours = ttlHours,
            nowMs = currentTime,
            idGenerator = idGenerator,
            imageUrl = imageUrl,
            mediaWidth = mediaWidth,
            mediaHeight = mediaHeight,
            voiceUrl = voiceUrl,
            mediaDurationMs = mediaDurationMs,
            videoUrl = videoUrl,
        )
        if (!result.isSuccess) {
            composerError = result.error
            return false
        }
        mutationVersion += 1
        data = result.data
        composerError = null
        showComposer = false
        persist(result.data, currentTime)
        return true
    }

    fun deleteCurrentStory(actorId: String): Boolean {
        val target = currentStory ?: return false
        val ringIndex = activeRingIndex ?: return false
        val currentTime = nowMs()
        val result = StoryPolicy.deleteStory(data, target.id, actorId, currentTime)
        if (!result.isSuccess) return false
        mutationVersion += 1
        data = result.data
        persist(result.data, currentTime)
        removeStoryFromViewer(target.id, result.data.viewedStoryIds, preferredRingIndex = ringIndex)
        return true
    }

    private fun reconcileOpenViewer(latestData: StoryStoreData, viewerId: String) {
        val ringIndex = activeRingIndex ?: return
        val currentOpenStoryId = currentStory?.id ?: return
        val storiesById = latestData.stories.associateBy { it.id }
        val updatedRings = viewerRings.mapNotNull { ring ->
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
        if (updatedRings.isEmpty()) {
            closeViewer()
            return
        }
        val keptRingIndex = updatedRings.indexOfFirst { ring -> ring.stories.any { it.id == currentOpenStoryId } }
        if (keptRingIndex >= 0) {
            val keptStoryIndex = updatedRings[keptRingIndex].stories.indexOfFirst { it.id == currentOpenStoryId }
            viewerRings = updatedRings
            activeRingIndex = keptRingIndex
            activeStoryIndex = keptStoryIndex.coerceAtLeast(0)
        } else {
            val safeRingIndex = ringIndex.coerceIn(0, updatedRings.lastIndex)
            viewerRings = updatedRings
            activeRingIndex = safeRingIndex
            activeStoryIndex = activeStoryIndex.coerceIn(0, updatedRings[safeRingIndex].stories.lastIndex)
        }
    }

    private fun removeStoryFromViewer(
        storyId: String,
        viewedStoryIds: Set<String>,
        preferredRingIndex: Int? = activeRingIndex,
    ) {
        val ringIndex = preferredRingIndex ?: return
        val updatedRings = viewerRings.mapIndexedNotNull { index, ring ->
            val remainingStories = ring.stories.filterNot { it.id == storyId }
            if (remainingStories.isEmpty()) {
                null
            } else if (remainingStories.size == ring.stories.size) {
                ring
            } else {
                ring.copy(
                    stories = remainingStories,
                    hasUnseen = remainingStories.any { it.id !in viewedStoryIds },
                    latestCreatedAtMs = remainingStories.last().createdAtMs,
                )
            }
        }
        if (updatedRings.isEmpty()) {
            closeViewer()
            return
        }
        val nextRingIndex = ringIndex.coerceIn(0, updatedRings.lastIndex)
        val nextStories = updatedRings[nextRingIndex].stories
        val nextStoryIndex = if (updatedRings.size == viewerRings.size) {
            activeStoryIndex.coerceIn(0, nextStories.lastIndex)
        } else {
            0
        }
        viewerRings = updatedRings
        activeRingIndex = nextRingIndex
        activeStoryIndex = nextStoryIndex
        isViewerPaused = false
    }

    fun updateCurrentPrivacy(actorId: String, privacy: StoryPrivacy): Boolean {
        val target = currentStory ?: return false
        val ringIndex = activeRingIndex ?: return false
        val currentTime = nowMs()
        val result = StoryPolicy.updatePrivacy(data, target.id, actorId, privacy, currentTime)
        val updatedStory = result.story ?: return false
        if (!result.isSuccess) return false
        mutationVersion += 1
        data = result.data
        persist(result.data, currentTime)
        viewerRings = viewerRings.mapIndexed { index, ring ->
            if (index != ringIndex) {
                ring
            } else {
                ring.copy(
                    stories = ring.stories.map { if (it.id == updatedStory.id) updatedStory else it },
                )
            }
        }
        return true
    }
}

@Composable
internal fun rememberStoryStripController(
    currentUserId: String,
    repository: StoryNetworkRepository = remember { StoryNetworkRepository() },
): StoryStripController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var syncRequestTick by remember(currentUserId) { mutableIntStateOf(0) }
    val controller = remember(context, currentUserId) {
        StoryStripController(
            persist = { updatedData, nowMs ->
                scope.launch(Dispatchers.IO) {
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    StoryPreferences.save(context, updatedData, nowMs = nowMs)
                    val activeVoiceUrls = updatedData.stories.mapNotNullTo(HashSet()) { it.voiceUrl }
                    StoryVoiceCache.pruneForUser(context, currentUserId, activeVoiceUrls)
                    val activeVideoUrls = updatedData.stories.mapNotNullTo(HashSet()) { it.videoUrl }
                    StoryVideoCache.pruneForUser(context, currentUserId, activeVideoUrls)
                }
            },
            trustServerVisibility = true,
        )
    }
    DisposableEffect(lifecycleOwner, currentUserId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                currentUserId.isNotBlank() &&
                BackgroundSessionGate.mayContinue(currentUserId)
            ) {
                syncRequestTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(context, currentUserId) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        val expectedVersion = controller.mutationVersion
        val loaded = withContext(Dispatchers.IO) {
            StoryPreferences.load(context)
        }
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        controller.applyLoadedData(loaded, expectedVersion)
    }
    LaunchedEffect(currentUserId, syncRequestTick) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        if (!BackgroundSessionGate.mayContinue(currentUserId)) return@LaunchedEffect
        val expectedVersion = controller.mutationVersion
        controller.isSyncing = true
        val result = repository.listStories()
        controller.isSyncing = false
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        result.onSuccess { snapshot ->
            controller.applySyncedFeed(snapshot, expectedVersion, currentUserId)
        }
    }
    LaunchedEffect(context, currentUserId) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        val application = context.applicationContext as? android.app.Application ?: return@LaunchedEffect
        val events = AppRuntime.realtimeDispatcherOrNull(application)?.socialEvents ?: return@LaunchedEffect
        events.filter { event ->
            event.kind == STORIES_CHANGED_EVENT_KIND &&
                CurrentSession.ownerUserId() == currentUserId &&
                BackgroundSessionGate.mayContinue(currentUserId)
        }.collect {
            syncRequestTick += 1
        }
    }
    return controller
}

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
