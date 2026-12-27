package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.util.StoryPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal class StoryStripController(
    private val persist: (StoryStoreData, Long) -> Unit = { _, _ -> },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    var data by mutableStateOf(StoryStoreData())
    var viewerRings by mutableStateOf<List<StoryRing>>(emptyList())
    var activeRingIndex by mutableStateOf<Int?>(null)
    var activeStoryIndex by mutableIntStateOf(0)
    var isViewerPaused by mutableStateOf(false)
    var showComposer by mutableStateOf(false)
    var composerError by mutableStateOf<StoryValidationError?>(null)
    var mutationVersion by mutableIntStateOf(0)
        private set

    val isViewerOpen: Boolean
        get() = currentRing != null && currentStory != null

    val currentRing: StoryRing?
        get() = activeRingIndex?.let { index -> viewerRings.getOrNull(index) }

    val currentStory: Story?
        get() = currentRing?.stories?.getOrNull(activeStoryIndex)

    fun applyLoadedData(loaded: StoryStoreData, expectedVersion: Int) {
        if (mutationVersion != expectedVersion) return
        data = StoryPolicy.normalizeData(loaded, nowMs = nowMs())
    }

    fun visibleRings(
        viewerId: String,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ): List<StoryRing> = StoryPolicy.buildRings(
        data = data,
        viewerId = viewerId,
        nowMs = nowMs(),
        contactIds = contactIds,
        closeFriendIds = closeFriendIds,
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
    }

    fun previousStory() {
        val ringIndex = activeRingIndex ?: return
        val step = StoryPolicy.previousStoryStep(viewerRings, ringIndex, activeStoryIndex) ?: return
        activeRingIndex = step.ringIndex
        activeStoryIndex = step.storyIndex
        isViewerPaused = false
    }

    fun markViewed(storyId: String) {
        val currentTime = nowMs()
        val updated = StoryPolicy.markViewed(data, storyId, currentTime)
        if (updated == data) return
        mutationVersion += 1
        data = updated
        persist(updated, currentTime)
    }

    fun openComposer() {
        composerError = null
        showComposer = true
    }

    fun closeComposer() {
        showComposer = false
        composerError = null
    }

    fun clearComposerError() {
        composerError = null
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

        val updatedRings = viewerRings.mapIndexedNotNull { index, ring ->
            if (index != ringIndex) {
                ring
            } else {
                val remainingStories = ring.stories.filterNot { it.id == target.id }
                if (remainingStories.isEmpty()) {
                    null
                } else {
                    ring.copy(
                        stories = remainingStories,
                        hasUnseen = remainingStories.any { it.id !in result.data.viewedStoryIds },
                        latestCreatedAtMs = remainingStories.last().createdAtMs,
                    )
                }
            }
        }
        if (updatedRings.isEmpty()) {
            closeViewer()
            return true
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
        return true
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
internal fun rememberStoryStripController(currentUserId: String): StoryStripController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context, currentUserId) {
        StoryStripController(
            persist = { updatedData, nowMs ->
                scope.launch(Dispatchers.IO) {
                    StoryPreferences.save(context, updatedData, nowMs = nowMs)
                }
            },
        )
    }
    LaunchedEffect(context, currentUserId) {
        if (currentUserId.isBlank()) return@LaunchedEffect
        val expectedVersion = controller.mutationVersion
        val loaded = withContext(Dispatchers.IO) {
            StoryPreferences.load(context)
        }
        controller.applyLoadedData(loaded, expectedVersion)
    }
    return controller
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
