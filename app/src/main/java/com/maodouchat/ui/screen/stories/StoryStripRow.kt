package com.maodouchat.ui.screen.stories

import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.network.api.mapStoryError
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ImagePicker
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVideoDraftException
import com.maodouchat.util.StoryVoiceCache
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun StoryStripHost(
    currentUserId: String,
    modifier: Modifier = Modifier,
    currentUserName: String = "",
    currentUserAvatar: String? = null,
) {
    if (currentUserId.isBlank()) return
    val context = LocalContext.current
    val repository = remember { StoryNetworkRepository() }
    val scope = rememberCoroutineScope()
    val controller = rememberStoryStripController(currentUserId, repository = repository)
    val myStoryLabel = stringResource(R.string.story_my_story)
    val displayAuthorName = currentUserName.trim().ifEmpty { myStoryLabel }
    val rings = controller.visibleRings(viewerId = currentUserId)
    val ownRing = rings.firstOrNull { it.isMine }
    val otherRings = rings.filterNot { it.isMine }

    val openCloseFriends: () -> Unit = {
        if (controller.isViewerOpen) controller.isViewerPaused = true
        controller.openCloseFriendsDialog()
        controller.isLoadingCloseFriends = true
        controller.closeFriendsError = null
        scope.launch {
            val (friendsResult, closeFriendsResult) = coroutineScope {
                val friendsDeferred = async { repository.listCandidateFriends() }
                val selectedDeferred = async { repository.getCloseFriends() }
                friendsDeferred.await() to selectedDeferred.await()
            }
            if (CurrentSession.ownerUserId() != currentUserId) return@launch
            controller.isLoadingCloseFriends = false
            friendsResult.onSuccess { controller.availableFriends = it }
                .onFailure { controller.closeFriendsError = mapStoryError(it) }
            closeFriendsResult.onSuccess { controller.closeFriendIds = it.toSet() }
                .onFailure { controller.closeFriendsError = mapStoryError(it) }
        }
    }

    StoryStripRow(
        myName = displayAuthorName,
        myAvatar = currentUserAvatar,
        ownRing = ownRing,
        otherRings = otherRings,
        onOpenOwn = { controller.openOwnSlot(viewerId = currentUserId) },
        onAddStory = { controller.openComposer() },
        onOpenRing = { otherRing ->
            val targetIndex = rings.indexOfFirst { it.authorId == otherRing.authorId }
            if (targetIndex >= 0) {
                controller.openRing(targetIndex, viewerId = currentUserId)
            }
        },
        modifier = modifier,
    )

    val activeRing = controller.currentRing
    val activeStory = controller.currentStory
    val viewersStoryId = controller.viewersStoryId
    LaunchedEffect(controller.showViewersDialog, viewersStoryId, controller.viewersRefreshTick, currentUserId) {
        if (!controller.showViewersDialog || viewersStoryId.isNullOrBlank()) return@LaunchedEffect
        if (!BackgroundSessionGate.mayContinue(currentUserId)) return@LaunchedEffect
        val targetStoryId = viewersStoryId
        if (controller.viewersSnapshot == null) {
            controller.isLoadingViewers = true
        }
        val result = repository.listStoryViewers(storyId = targetStoryId)
        if (CurrentSession.ownerUserId() != currentUserId) return@LaunchedEffect
        result.onSuccess { snapshot ->
            controller.applyLoadedViewers(targetStoryId, snapshot)
        }.onFailure { failure ->
            controller.applyViewersError(targetStoryId, mapStoryError(failure))
        }
    }

    if (controller.isViewerOpen && activeRing != null && activeStory != null) {
        StoryViewerDialog(
            ring = activeRing,
            story = activeStory,
            storyIndex = controller.activeStoryIndex,
            isPaused = controller.isViewerPaused,
            error = controller.viewerError,
            isBusy = controller.isMutating,
            isViewersOpen = controller.showViewersDialog,
            onClearError = controller::clearViewerError,
            onTogglePause = controller::togglePause,
            onPrevious = controller::previousStory,
            onNext = controller::nextStory,
            onMarkViewed = { storyId ->
                val changed = controller.markViewed(storyId)
                if (changed) {
                    scope.launch {
                        repository.markViewed(storyId = storyId)
                    }
                }
            },
            onAddStory = {
                controller.closeViewer()
                controller.openComposer()
            },
            onManageCloseFriends = openCloseFriends,
            onOpenViewers = {
                controller.openViewersDialog(activeStory.id)
            },
            onReact = { emoji ->
                if (controller.isMutating) return@StoryViewerDialog
                val targetStoryId = activeStory.id
                if (emoji == activeStory.myReaction) return@StoryViewerDialog
                controller.isMutating = true
                controller.viewerError = null
                scope.launch {
                    val result = if (emoji == null) {
                        repository.removeReaction(storyId = targetStoryId)
                    } else {
                        repository.setReaction(storyId = targetStoryId, emoji = emoji)
                    }
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isMutating = false
                    result.onSuccess { serverReaction ->
                        controller.applyServerReaction(targetStoryId, serverReaction)
                    }.onFailure { failure ->
                        if (controller.currentStory?.id == targetStoryId) {
                            controller.viewerError = mapStoryError(failure)
                        }
                    }
                }
            },
            onChangePrivacy = { privacy ->
                if (controller.isMutating) return@StoryViewerDialog
                controller.isMutating = true
                controller.viewerError = null
                val targetStoryId = activeStory.id
                scope.launch {
                    val result = repository.updatePrivacy(storyId = targetStoryId, privacy = privacy)
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isMutating = false
                    result.onSuccess { updated ->
                        controller.applyServerUpdatedStory(updated)
                    }.onFailure { failure ->
                        controller.viewerError = mapStoryError(failure)
                    }
                }
            },
            onDelete = {
                if (controller.isMutating) return@StoryViewerDialog
                controller.isMutating = true
                controller.viewerError = null
                val targetStoryId = activeStory.id
                scope.launch {
                    val result = repository.deleteStory(storyId = targetStoryId)
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isMutating = false
                    result.onSuccess {
                        controller.applyServerDeletedStory(targetStoryId)
                    }.onFailure { failure ->
                        controller.viewerError = mapStoryError(failure)
                    }
                }
            },
            resolveVoiceFile = { voiceUrl ->
                withContext(Dispatchers.IO) {
                    if (CurrentSession.ownerUserId() != currentUserId) {
                        return@withContext Result.failure(IllegalStateException("session changed"))
                    }
                    StoryVoiceCache.loadOrDownload(context, currentUserId, voiceUrl) { target ->
                        repository.downloadStoryVoice(voiceUrl = voiceUrl, target = target)
                    }
                }
            },
            resolveVideoFile = { videoUrl ->
                withContext(Dispatchers.IO) {
                    if (CurrentSession.ownerUserId() != currentUserId) {
                        return@withContext Result.failure(IllegalStateException("session changed"))
                    }
                    StoryVideoCache.loadOrDownload(context, currentUserId, videoUrl) { target ->
                        repository.downloadStoryVideo(videoUrl = videoUrl, target = target)
                    }
                }
            },
            onDismiss = controller::closeViewer,
            nowMsProvider = controller::effectiveNowMs,
        )
    }

    if (controller.showViewersDialog) {
        StoryViewersDialog(
            snapshot = controller.viewersSnapshot,
            isLoading = controller.isLoadingViewers,
            error = controller.viewersError,
            onRetry = controller::refreshViewers,
            onDismiss = controller::closeViewersDialog,
            nowMsProvider = controller::effectiveNowMs,
        )
    }

    if (controller.showComposer) {
        StoryComposerDialog(
            error = controller.composerError,
            isPublishing = controller.isPublishing,
            closeFriendsCount = controller.closeFriendIds.size,
            onManageCloseFriends = openCloseFriends,
            onClearError = controller::clearComposerError,
            onVoiceDraftError = { draftError -> controller.composerError = draftError },
            onVideoDraftError = { draftError -> controller.composerError = draftError },
            onPublishVideo = { text, caption, backgroundPresetId, privacy, ttlHours, videoUri, videoDurationMs ->
                if (controller.isPublishing) return@StoryComposerDialog
                val localError = StoryPolicy.validateDraft(
                    text = text,
                    caption = caption,
                    ttlHours = ttlHours,
                    hasVideo = true,
                    videoDurationMs = videoDurationMs,
                )
                if (localError != null) {
                    controller.composerError = localError
                    return@StoryComposerDialog
                }
                controller.isPublishing = true
                controller.composerError = null
                scope.launch {
                    var tempFile: File? = null
                    try {
                        val copyResult = withContext(Dispatchers.IO) {
                            StoryVideoCache.copyUriToTempFile(context, videoUri.toUri())
                        }
                        val copied = copyResult.getOrNull()
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        if (copied == null) {
                            controller.isPublishing = false
                            controller.composerError = (copyResult.exceptionOrNull() as? StoryVideoDraftException)?.error
                                ?: StoryValidationError.INVALID_VIDEO
                            return@launch
                        }
                        tempFile = copied
                        val metaResult = withContext(Dispatchers.IO) {
                            StoryVideoCache.readVideoMetadata(copied)
                        }
                        val metadata = metaResult.getOrNull()
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        if (metadata == null) {
                            controller.isPublishing = false
                            controller.composerError = (metaResult.exceptionOrNull() as? StoryVideoDraftException)?.error
                                ?: StoryValidationError.INVALID_VIDEO
                            return@launch
                        }
                        val uploadResult = repository.uploadStoryVideo(
                            file = copied,
                            durationMs = metadata.durationMs,
                        )
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        val uploadedVideo = uploadResult.getOrNull()
                        if (uploadedVideo == null) {
                            controller.isPublishing = false
                            controller.composerError = mapStoryError(uploadResult.exceptionOrNull())
                            return@launch
                        }
                        val result = repository.createStory(
                            text = text,
                            caption = caption,
                            backgroundPresetId = backgroundPresetId,
                            privacy = privacy,
                            ttlHours = ttlHours,
                            videoUrl = uploadedVideo.videoUrl,
                        )
                        if (result.isFailure && CurrentSession.ownerUserId() == currentUserId) {
                            withContext(NonCancellable) {
                                repository.deleteStoryVideo(filename = uploadedVideo.filename)
                            }
                        }
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        controller.isPublishing = false
                        result.onSuccess { created ->
                            controller.applyServerCreatedStory(created)
                        }.onFailure { failure ->
                            controller.composerError = mapStoryError(failure)
                        }
                    } finally {
                        val toDelete = tempFile
                        if (toDelete != null) {
                            withContext(NonCancellable + Dispatchers.IO) {
                                StoryVideoCache.deleteTempFile(context, toDelete)
                            }
                        }
                    }
                }
            },
            onPublishVoice = { text, caption, backgroundPresetId, privacy, ttlHours, voicePath, voiceDurationMs ->
                if (controller.isPublishing) return@StoryComposerDialog
                val localError = StoryPolicy.validateDraft(
                    text = text,
                    caption = caption,
                    ttlHours = ttlHours,
                    hasVoice = true,
                    voiceDurationMs = voiceDurationMs,
                )
                if (localError != null) {
                    controller.composerError = localError
                    return@StoryComposerDialog
                }
                controller.isPublishing = true
                controller.composerError = null
                scope.launch {
                    val encoded = withContext(Dispatchers.IO) {
                        runCatching {
                            val file = File(voicePath)
                            val size = file.length()
                            if (!file.isFile || size !in 1L..StoryPolicy.MAX_VOICE_BYTES.toLong()) {
                                null
                            } else {
                                Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                            }
                        }.getOrNull()
                    }
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    if (encoded.isNullOrBlank()) {
                        controller.isPublishing = false
                        controller.composerError = StoryValidationError.INVALID_VOICE
                        return@launch
                    }
                    val uploadResult = repository.uploadStoryVoice(
                        base64Data = encoded,
                        durationMs = voiceDurationMs,
                    )
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    val uploadedVoice = uploadResult.getOrNull()
                    if (uploadedVoice == null) {
                        controller.isPublishing = false
                        controller.composerError = mapStoryError(uploadResult.exceptionOrNull())
                        return@launch
                    }
                    val result = repository.createStory(
                        text = text,
                        caption = caption,
                        backgroundPresetId = backgroundPresetId,
                        privacy = privacy,
                        ttlHours = ttlHours,
                        voiceUrl = uploadedVoice.voiceUrl,
                    )
                    if (result.isFailure && CurrentSession.ownerUserId() == currentUserId) {
                        withContext(NonCancellable) {
                            repository.deleteStoryVoice(filename = uploadedVoice.filename)
                        }
                    }
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isPublishing = false
                    result.onSuccess { created ->
                        withContext(Dispatchers.IO) {
                            StoryVoiceCache.deleteTempRecording(context, voicePath)
                        }
                        controller.applyServerCreatedStory(created)
                    }.onFailure { failure ->
                        controller.composerError = mapStoryError(failure)
                    }
                }
            },
            onPublish = { text, caption, backgroundPresetId, privacy, ttlHours, imageUri ->
                if (controller.isPublishing) return@StoryComposerDialog
                val hasImage = !imageUri.isNullOrBlank()
                val localError = StoryPolicy.validateDraft(text, caption, ttlHours, hasImage = hasImage)
                if (localError != null) {
                    controller.composerError = localError
                    return@StoryComposerDialog
                }
                controller.isPublishing = true
                controller.composerError = null
                scope.launch {
                    val uploadedImage = if (hasImage) {
                        val encoded = withContext(Dispatchers.IO) {
                            ImagePicker.uriToBase64(
                                context = context,
                                uri = imageUri.toUri(),
                                maxWidth = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                                quality = StoryPolicy.UPLOAD_IMAGE_QUALITY,
                            )
                        }
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        if (encoded.isNullOrBlank()) {
                            controller.isPublishing = false
                            controller.composerError = StoryValidationError.INVALID_IMAGE
                            return@launch
                        }
                        val uploadResult = repository.uploadStoryImage(base64Data = encoded)
                        if (CurrentSession.ownerUserId() != currentUserId) return@launch
                        val uploaded = uploadResult.getOrNull()
                        if (uploaded == null) {
                            controller.isPublishing = false
                            controller.composerError = mapStoryError(uploadResult.exceptionOrNull())
                            return@launch
                        }
                        uploaded
                    } else {
                        null
                    }
                    val result = repository.createStory(
                        text = text,
                        caption = caption,
                        backgroundPresetId = backgroundPresetId,
                        privacy = privacy,
                        ttlHours = ttlHours,
                        imageUrl = uploadedImage?.imageUrl,
                    )
                    if (result.isFailure && uploadedImage != null && CurrentSession.ownerUserId() == currentUserId) {
                        withContext(NonCancellable) {
                            repository.deleteStoryImage(filename = uploadedImage.filename)
                        }
                    }
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isPublishing = false
                    result.onSuccess { created ->
                        controller.applyServerCreatedStory(created)
                    }.onFailure { failure ->
                        controller.composerError = mapStoryError(failure)
                    }
                }
            },
            onDismiss = controller::closeComposer,
        )
    }

    if (controller.showCloseFriendsDialog) {
        StoryCloseFriendsDialog(
            friends = controller.availableFriends,
            selectedIds = controller.closeFriendIds,
            isLoading = controller.isLoadingCloseFriends,
            isSaving = controller.isSavingCloseFriends,
            error = controller.closeFriendsError,
            onSave = { nextSelection ->
                controller.isSavingCloseFriends = true
                controller.closeFriendsError = null
                scope.launch {
                    val result = repository.replaceCloseFriends(friendIds = nextSelection.toList())
                    if (CurrentSession.ownerUserId() != currentUserId) return@launch
                    controller.isSavingCloseFriends = false
                    result.onSuccess { savedIds ->
                        controller.closeFriendIds = savedIds.toSet()
                        controller.showCloseFriendsDialog = false
                        controller.closeFriendsError = null
                    }.onFailure { failure ->
                        controller.closeFriendsError = mapStoryError(failure)
                    }
                }
            },
            onDismiss = controller::closeCloseFriendsDialog,
        )
    }
}

@Composable
internal fun StoryStripRow(
    myName: String,
    myAvatar: String?,
    ownRing: StoryRing?,
    otherRings: List<StoryRing>,
    onOpenOwn: () -> Unit,
    onAddStory: () -> Unit,
    onOpenRing: (StoryRing) -> Unit,
    modifier: Modifier = Modifier,
) {
    val addDescription = stringResource(R.string.story_add_cd)
    val openMineDescription = stringResource(R.string.story_open_mine_cd)
    val myLabel = stringResource(R.string.story_my_story)

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = MaodouDesign.Spacing.md,
            vertical = MaodouDesign.Spacing.tight,
        ),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        item(key = "story_mine") {
            StoryRingItem(
                label = myLabel,
                avatarName = myName,
                avatarUrl = myAvatar,
                hasStories = ownRing != null,
                hasUnseen = ownRing?.hasUnseen == true,
                showAddBadge = true,
                openContentDescription = if (ownRing != null) openMineDescription else addDescription,
                addContentDescription = addDescription,
                onClick = onOpenOwn,
                onAddClick = onAddStory,
            )
        }
        itemsIndexed(otherRings, key = { _, ring -> ring.authorId }) { _, ring ->
            val openLabel = stringResource(R.string.story_open_cd, ring.authorName)
            val unseenLabel = stringResource(R.string.story_unseen_cd)
            val fullDescription = if (ring.hasUnseen) "$openLabel, $unseenLabel" else openLabel
            StoryRingItem(
                label = ring.authorName,
                avatarName = ring.authorName,
                avatarUrl = ring.authorAvatar,
                hasStories = true,
                hasUnseen = ring.hasUnseen,
                showAddBadge = false,
                openContentDescription = fullDescription,
                addContentDescription = addDescription,
                onClick = { onOpenRing(ring) },
                onAddClick = {},
            )
        }
    }
}

@Composable
private fun StoryRingItem(
    label: String,
    avatarName: String,
    avatarUrl: String?,
    hasStories: Boolean,
    hasUnseen: Boolean,
    showAddBadge: Boolean,
    openContentDescription: String,
    addContentDescription: String,
    onClick: () -> Unit,
    onAddClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val ringBrush: Brush = when {
        !hasStories -> SolidColor(colorScheme.outlineVariant.copy(alpha = 0.55f))
        hasUnseen -> Brush.linearGradient(
            colors = listOf(colorScheme.primary, colorScheme.tertiary),
        )
        else -> SolidColor(colorScheme.outlineVariant)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(MaodouDesign.Story.itemWidth)
            .semantics(mergeDescendants = false) {
                contentDescription = openContentDescription
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = MaodouDesign.Spacing.xxs),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(MaodouDesign.Story.ringSize),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(MaodouDesign.Story.ringSize)
                    .clip(CircleShape)
                    .border(
                        width = MaodouDesign.Story.ringStroke,
                        brush = ringBrush,
                        shape = CircleShape,
                    )
                    .padding(MaodouDesign.Story.ringGap),
            ) {
                Avatar(
                    name = avatarName,
                    avatarUrl = avatarUrl,
                    size = AvatarSize.MD,
                )
            }
            if (showAddBadge) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(MaodouDesign.Story.addBadgeSize)
                        .clip(CircleShape)
                        .background(colorScheme.primary)
                        .border(
                            width = MaodouDesign.Stroke.bubbleBorder,
                            color = colorScheme.surface,
                            shape = CircleShape,
                        )
                        .then(
                            if (hasStories) {
                                Modifier
                                    .semantics { contentDescription = addContentDescription }
                                    .clickable(role = Role.Button, onClick = onAddClick)
                            } else {
                                Modifier.clearAndSetSemantics {}
                            },
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(MaodouDesign.Story.addBadgeIcon),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (hasUnseen) colorScheme.onSurface else colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
