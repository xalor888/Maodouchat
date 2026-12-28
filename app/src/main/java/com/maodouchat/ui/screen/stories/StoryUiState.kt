package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.network.api.StoryFeedSnapshot
import java.util.UUID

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
    var showReportDialog by mutableStateOf(false)
    var reportStoryId by mutableStateOf<String?>(null)
    var isReporting by mutableStateOf(false)
    var reportedStoryIds by mutableStateOf<Set<String>>(emptySet())
    var mutationVersion by mutableIntStateOf(0)
        private set

    private var syncGeneration = 0
    private var publishGeneration = 0
    private var viewerMutationGeneration = 0
    private var closeFriendsLoadGeneration = 0
    private var closeFriendsSaveGeneration = 0
    private var viewersLoadGeneration = 0
    private var reportGeneration = 0

    val isViewerOpen: Boolean
        get() = currentRing != null && currentStory != null

    val currentRing: StoryRing?
        get() = activeRingIndex?.let { index -> viewerRings.getOrNull(index) }

    val currentStory: Story?
        get() = currentRing?.stories?.getOrNull(activeStoryIndex)

    fun effectiveNowMs(): Long = nowMs() + serverTimeOffsetMs

    fun beginSync(): Int {
        syncGeneration += 1
        isSyncing = true
        return syncGeneration
    }

    fun finishSync(generation: Int) {
        if (generation == syncGeneration) {
            isSyncing = false
        }
    }

    fun beginPublish(): Int? {
        if (isPublishing) return null
        publishGeneration += 1
        isPublishing = true
        composerError = null
        return publishGeneration
    }

    fun failPublish(generation: Int, error: StoryValidationError) {
        if (generation != publishGeneration) return
        isPublishing = false
        composerError = error
    }

    fun finishPublish(generation: Int) {
        if (generation == publishGeneration) {
            isPublishing = false
        }
    }

    fun beginViewerMutation(): Int? {
        if (isMutating) return null
        viewerMutationGeneration += 1
        isMutating = true
        viewerError = null
        return viewerMutationGeneration
    }

    fun applyViewerMutationError(
        storyId: String,
        error: StoryValidationError,
        generation: Int? = null,
    ) {
        if (generation != null && generation != viewerMutationGeneration) return
        if (currentStory?.id == storyId) {
            viewerError = error
        }
    }

    fun finishViewerMutation(generation: Int) {
        if (generation == viewerMutationGeneration) {
            isMutating = false
        }
    }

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

    fun applyServerCreatedStory(story: Story, expectedGeneration: Int? = null): Story {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.upsertStory(data, story, viewed = false, nowMs = currentTime)
        commitData(updated, currentTime)
        if (expectedGeneration == null || expectedGeneration == publishGeneration) {
            composerError = null
            showComposer = false
            isPublishing = false
        }
        return story
    }

    fun applyServerUpdatedStory(story: Story, expectedGeneration: Int? = null) {
        val currentTime = effectiveNowMs()
        val viewed = if (story.id in data.viewedStoryIds) true else null
        val updated = StoryPolicy.upsertStory(data, story, viewed = viewed, nowMs = currentTime)
        commitData(updated, currentTime)
        if (expectedGeneration == null || expectedGeneration == viewerMutationGeneration) {
            viewerError = null
            isMutating = false
        }
        viewerRings = replaceStoryInRings(viewerRings, story, updated.viewedStoryIds)
    }

    fun applyServerDeletedStory(storyId: String, expectedGeneration: Int? = null) {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.removeStoryById(data, storyId, nowMs = currentTime)
        commitData(updated, currentTime)
        if (expectedGeneration == null || expectedGeneration == viewerMutationGeneration) {
            viewerError = null
            isMutating = false
        }
        removeStoryFromViewer(storyId, updated.viewedStoryIds)
        if (viewersStoryId == storyId) {
            closeViewersDialog()
        }
        if (reportStoryId == storyId) {
            dismissReportDialogState()
        }
    }

    fun applyServerReaction(storyId: String, myReaction: String?, expectedGeneration: Int? = null) {
        val currentTime = effectiveNowMs()
        val normalizedReaction = StoryPolicy.normalizeReaction(myReaction)
        val existing = data.stories.firstOrNull { it.id == storyId } ?: return
        val updatedStory = existing.copy(myReaction = normalizedReaction)
        val viewed = if (normalizedReaction != null || storyId in data.viewedStoryIds) true else null
        val updated = StoryPolicy.upsertStory(data, updatedStory, viewed = viewed, nowMs = currentTime)
        commitData(updated, currentTime)
        if (expectedGeneration == null || expectedGeneration == viewerMutationGeneration) {
            viewerError = null
            isMutating = false
        }
        viewerRings = replaceStoryInRings(viewerRings, updatedStory, updated.viewedStoryIds)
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
        dismissReportDialogState()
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
        dismissReportDialogState()
    }

    fun previousStory() {
        val ringIndex = activeRingIndex ?: return
        val step = StoryPolicy.previousStoryStep(viewerRings, ringIndex, activeStoryIndex) ?: return
        activeRingIndex = step.ringIndex
        activeStoryIndex = step.storyIndex
        isViewerPaused = false
        viewerError = null
        closeViewersDialog()
        dismissReportDialogState()
    }

    fun markViewed(storyId: String): Boolean {
        val currentTime = effectiveNowMs()
        val updated = StoryPolicy.markViewed(data, storyId, currentTime)
        if (updated == data) return false
        commitData(updated, currentTime)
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

    fun beginCloseFriendsLoad(): Int {
        closeFriendsLoadGeneration += 1
        isLoadingCloseFriends = true
        closeFriendsError = null
        return closeFriendsLoadGeneration
    }

    fun applyCloseFriendsLoadResult(
        generation: Int,
        friendsResult: Result<List<UserDto>>,
        closeFriendsResult: Result<List<String>>,
        errorMapper: (Throwable?) -> StoryValidationError,
    ) {
        if (generation != closeFriendsLoadGeneration || !showCloseFriendsDialog) return
        isLoadingCloseFriends = false
        friendsResult.onSuccess { availableFriends = it }
            .onFailure { closeFriendsError = errorMapper(it) }
        closeFriendsResult.onSuccess { closeFriendIds = it.toSet() }
            .onFailure { closeFriendsError = errorMapper(it) }
    }

    fun finishCloseFriendsLoad(generation: Int) {
        if (generation == closeFriendsLoadGeneration) {
            isLoadingCloseFriends = false
        }
    }

    fun beginCloseFriendsSave(): Int? {
        if (isSavingCloseFriends) return null
        closeFriendsSaveGeneration += 1
        isSavingCloseFriends = true
        closeFriendsError = null
        return closeFriendsSaveGeneration
    }

    fun applyCloseFriendsSaved(generation: Int, savedIds: Collection<String>) {
        if (generation != closeFriendsSaveGeneration) return
        closeFriendIds = savedIds.toSet()
        isSavingCloseFriends = false
        showCloseFriendsDialog = false
        closeFriendsError = null
    }

    fun applyCloseFriendsSaveError(generation: Int, error: StoryValidationError) {
        if (generation != closeFriendsSaveGeneration) return
        isSavingCloseFriends = false
        closeFriendsError = error
    }

    fun finishCloseFriendsSave(generation: Int) {
        if (generation == closeFriendsSaveGeneration) {
            isSavingCloseFriends = false
        }
    }

    fun closeCloseFriendsDialog() {
        if (isSavingCloseFriends) return
        closeFriendsLoadGeneration += 1
        isLoadingCloseFriends = false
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
        viewersLoadGeneration += 1
        showViewersDialog = false
        viewersStoryId = null
        viewersSnapshot = null
        isLoadingViewers = false
        viewersError = null
    }

    fun beginViewersLoad(storyId: String): Int? {
        if (!showViewersDialog || viewersStoryId != storyId || storyId.isBlank()) return null
        viewersLoadGeneration += 1
        if (viewersSnapshot == null) {
            isLoadingViewers = true
        }
        return viewersLoadGeneration
    }

    fun applyLoadedViewers(
        storyId: String,
        snapshot: StoryViewersSnapshot,
        generation: Int? = null,
    ) {
        if (!showViewersDialog || viewersStoryId != storyId) return
        if (generation != null && generation != viewersLoadGeneration) return
        viewersSnapshot = snapshot
        isLoadingViewers = false
        viewersError = null
    }

    fun applyViewersError(
        storyId: String,
        error: StoryValidationError,
        generation: Int? = null,
    ) {
        if (!showViewersDialog || viewersStoryId != storyId) return
        if (generation != null && generation != viewersLoadGeneration) return
        isLoadingViewers = false
        viewersError = error
    }

    fun finishViewersLoad(generation: Int) {
        if (generation == viewersLoadGeneration) {
            isLoadingViewers = false
        }
    }

    fun openReportDialog(storyId: String) {
        if (storyId.isBlank() || isReporting) return
        reportStoryId = storyId
        showReportDialog = true
        isViewerPaused = true
        viewerError = null
    }

    fun closeReportDialog() {
        if (isReporting) return
        dismissReportDialogState()
    }

    fun beginReport(storyId: String): Int? {
        if (isReporting || storyId.isBlank()) return null
        reportGeneration += 1
        isReporting = true
        viewerError = null
        dismissReportDialogState()
        return reportGeneration
    }

    fun applyReportSuccess(storyId: String, generation: Int) {
        if (generation != reportGeneration) return
        isReporting = false
        dismissReportDialogState()
        reportedStoryIds = reportedStoryIds + storyId
        viewerError = null
    }

    fun applyReportError(storyId: String, error: StoryValidationError, generation: Int) {
        if (generation != reportGeneration) return
        isReporting = false
        dismissReportDialogState()
        if (currentStory?.id == storyId) {
            viewerError = error
        }
    }

    fun finishReport(generation: Int) {
        if (generation == reportGeneration) {
            isReporting = false
        }
    }

    private fun dismissReportDialogState() {
        showReportDialog = false
        reportStoryId = null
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
        val currentTime = effectiveNowMs()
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
        commitData(result.data, currentTime)
        composerError = null
        showComposer = false
        return true
    }

    fun deleteCurrentStory(actorId: String): Boolean {
        val target = currentStory ?: return false
        val ringIndex = activeRingIndex ?: return false
        val currentTime = effectiveNowMs()
        val result = StoryPolicy.deleteStory(data, target.id, actorId, currentTime)
        if (!result.isSuccess) return false
        commitData(result.data, currentTime)
        removeStoryFromViewer(target.id, result.data.viewedStoryIds, preferredRingIndex = ringIndex)
        return true
    }

    private fun reconcileOpenViewer(latestData: StoryStoreData, viewerId: String) {
        val ringIndex = activeRingIndex ?: return
        val nextSelection = reconcileStoryRings(
            rings = viewerRings,
            activeRingIndex = ringIndex,
            activeStoryIndex = activeStoryIndex,
            latestData = latestData,
            viewerId = viewerId,
        )
        if (nextSelection == null) {
            closeViewer()
            return
        }
        viewerRings = nextSelection.rings
        activeRingIndex = nextSelection.activeRingIndex
        activeStoryIndex = nextSelection.activeStoryIndex
        val activeReportId = reportStoryId
        if (activeReportId != null && latestData.stories.none { it.id == activeReportId }) {
            dismissReportDialogState()
        }
    }

    private fun removeStoryFromViewer(
        storyId: String,
        viewedStoryIds: Set<String>,
        preferredRingIndex: Int? = activeRingIndex,
    ) {
        val ringIndex = preferredRingIndex ?: return
        val nextSelection = removeStoryFromRings(
            rings = viewerRings,
            storyId = storyId,
            activeRingIndex = activeRingIndex ?: ringIndex,
            activeStoryIndex = activeStoryIndex,
            viewedStoryIds = viewedStoryIds,
            preferredRingIndex = ringIndex,
        )
        if (nextSelection == null) {
            closeViewer()
            return
        }
        viewerRings = nextSelection.rings
        activeRingIndex = nextSelection.activeRingIndex
        activeStoryIndex = nextSelection.activeStoryIndex
        isViewerPaused = false
    }

    fun updateCurrentPrivacy(actorId: String, privacy: StoryPrivacy): Boolean {
        val target = currentStory ?: return false
        val currentTime = effectiveNowMs()
        val result = StoryPolicy.updatePrivacy(data, target.id, actorId, privacy, currentTime)
        val updatedStory = result.story ?: return false
        if (!result.isSuccess) return false
        commitData(result.data, currentTime)
        viewerRings = replaceStoryInRings(viewerRings, updatedStory, result.data.viewedStoryIds)
        return true
    }

    private fun commitData(updated: StoryStoreData, currentTime: Long) {
        mutationVersion += 1
        data = updated
        persist(updated, currentTime)
    }
}
