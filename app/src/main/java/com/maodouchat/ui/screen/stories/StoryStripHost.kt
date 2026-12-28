package com.maodouchat.ui.screen.stories

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.screen.chatdetail.ReportDialog
import com.maodouchat.util.ImagePicker
import com.maodouchat.util.StoryVideoCache
import com.maodouchat.util.StoryVoiceCache
import kotlinx.coroutines.Dispatchers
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
    val actions = remember(context, currentUserId, controller, repository, scope) {
        StoryStripActions(
            currentUserId = currentUserId,
            controller = controller,
            repository = repository,
            scope = scope,
            mediaOps = createStoryPublishMediaOps(
                context = context,
                currentUserId = currentUserId,
                repository = repository,
            ),
        )
    }
    val myStoryLabel = stringResource(R.string.story_my_story)
    val displayAuthorName = currentUserName.trim().ifEmpty { myStoryLabel }
    val rings = controller.visibleRings(viewerId = currentUserId)
    val ownRing = rings.firstOrNull { it.isMine }
    val otherRings = rings.filterNot { it.isMine }

    StoryStripRow(
        myName = displayAuthorName,
        myAvatar = currentUserAvatar,
        ownRing = ownRing,
        otherRings = otherRings,
        onOpenOwn = { controller.openOwnSlot(viewerId = currentUserId) },
        onAddStory = controller::openComposer,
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
        actions.loadViewers(viewersStoryId)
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
            isReportOpen = controller.showReportDialog,
            isReporting = controller.isReporting,
            reportSubmitted = activeStory.id in controller.reportedStoryIds,
            onClearError = controller::clearViewerError,
            onTogglePause = controller::togglePause,
            onPrevious = controller::previousStory,
            onNext = controller::nextStory,
            onMarkViewed = actions::markViewed,
            onAddStory = {
                controller.closeViewer()
                controller.openComposer()
            },
            onManageCloseFriends = actions::openCloseFriends,
            onOpenViewers = { controller.openViewersDialog(activeStory.id) },
            onRequestReport = { controller.openReportDialog(activeStory.id) },
            onReact = { emoji ->
                actions.reactToStory(
                    storyId = activeStory.id,
                    currentReaction = activeStory.myReaction,
                    emoji = emoji,
                )
            },
            onChangePrivacy = { privacy -> actions.changePrivacy(activeStory.id, privacy) },
            onDelete = { actions.deleteStory(activeStory.id) },
            resolveVoiceFile = actions::resolveVoiceFile,
            resolveVideoFile = actions::resolveVideoFile,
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
            onManageCloseFriends = actions::openCloseFriends,
            onClearError = controller::clearComposerError,
            onVoiceDraftError = { draftError -> controller.composerError = draftError },
            onVideoDraftError = { draftError -> controller.composerError = draftError },
            onPublishVideo = { text, caption, backgroundPresetId, privacy, ttlHours, videoUri, videoDurationMs ->
                actions.publishVideo(
                    request = StoryDraftRequest(text, caption, backgroundPresetId, privacy, ttlHours),
                    videoUri = videoUri,
                    videoDurationMs = videoDurationMs,
                )
            },
            onPublishVoice = { text, caption, backgroundPresetId, privacy, ttlHours, voicePath, voiceDurationMs ->
                actions.publishVoice(
                    request = StoryDraftRequest(text, caption, backgroundPresetId, privacy, ttlHours),
                    voicePath = voicePath,
                    voiceDurationMs = voiceDurationMs,
                )
            },
            onPublish = { text, caption, backgroundPresetId, privacy, ttlHours, imageUri ->
                actions.publishTextOrImage(
                    request = StoryDraftRequest(text, caption, backgroundPresetId, privacy, ttlHours),
                    imageUri = imageUri,
                )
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
            onSave = actions::saveCloseFriends,
            onDismiss = controller::closeCloseFriendsDialog,
        )
    }

    val pendingReportStoryId = controller.reportStoryId
    if (controller.showReportDialog && pendingReportStoryId != null) {
        ReportDialog(
            title = stringResource(R.string.story_report_title),
            onDismiss = controller::closeReportDialog,
            onReport = { reason, description ->
                actions.reportStory(pendingReportStoryId, reason, description)
            },
        )
    }
}

private fun createStoryPublishMediaOps(
    context: Context,
    currentUserId: String,
    repository: StoryNetworkRepository,
): StoryPublishMediaOps = StoryPublishMediaOps(
    copyVideoToTemp = { videoUri ->
        withContext(Dispatchers.IO) {
            StoryVideoCache.copyUriToTempFile(context, videoUri.toUri())
        }
    },
    readVideoMetadata = { file ->
        withContext(Dispatchers.IO) {
            StoryVideoCache.readVideoMetadata(file)
        }
    },
    deleteVideoTemp = { file ->
        withContext(Dispatchers.IO) {
            StoryVideoCache.deleteTempFile(context, file)
        }
    },
    encodeVoiceBase64 = { voicePath ->
        withContext(Dispatchers.IO) {
            runCatching {
                val file = File(voicePath)
                val size = file.length()
                if (!file.isFile || size !in 1L..StoryPolicy.MAX_VOICE_BYTES.toLong()) {
                    null
                } else {
                    val bytes = file.readBytes()
                    if (bytes.isEmpty() || bytes.size > StoryPolicy.MAX_VOICE_BYTES) {
                        null
                    } else {
                        Base64.encodeToString(bytes, Base64.NO_WRAP)
                    }
                }
            }.getOrNull()
        }
    },
    deleteVoiceTemp = { voicePath ->
        withContext(Dispatchers.IO) {
            StoryVoiceCache.deleteTempRecording(context, voicePath)
        }
    },
    encodeImageBase64 = { imageUri ->
        withContext(Dispatchers.IO) {
            ImagePicker.uriToBase64(
                context = context,
                uri = imageUri.toUri(),
                maxWidth = StoryPolicy.MAX_UPLOAD_IMAGE_DIMENSION,
                quality = StoryPolicy.UPLOAD_IMAGE_QUALITY,
            )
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
)
