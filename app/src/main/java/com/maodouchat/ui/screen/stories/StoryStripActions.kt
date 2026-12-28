package com.maodouchat.ui.screen.stories

import com.maodouchat.data.repository.ModerationNetworkRepository
import com.maodouchat.data.repository.StoryNetworkRepository
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.network.api.mapStoryError
import com.maodouchat.network.api.mapStoryReportError
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.StoryVideoDraftException
import com.maodouchat.util.StoryVideoLocalMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class StoryPublishMediaOps(
    val copyVideoToTemp: suspend (String) -> Result<File>,
    val readVideoMetadata: suspend (File) -> Result<StoryVideoLocalMetadata>,
    val deleteVideoTemp: suspend (File) -> Unit,
    val encodeVoiceBase64: suspend (String) -> String?,
    val deleteVoiceTemp: suspend (String) -> Unit,
    val encodeImageBase64: suspend (String) -> String?,
    val resolveVoiceFile: suspend (String) -> Result<File>,
    val resolveVideoFile: suspend (String) -> Result<File>,
)

internal data class StoryDraftRequest(
    val text: String,
    val caption: String,
    val backgroundPresetId: String,
    val privacy: StoryPrivacy,
    val ttlHours: Int,
)

private sealed interface PreparedStoryMediaResult {
    data class Ready(
        val imageUrl: String? = null,
        val voiceUrl: String? = null,
        val videoUrl: String? = null,
        val rollbackRemote: suspend () -> Unit = {},
        val cleanupOnSuccess: suspend () -> Unit = {},
    ) : PreparedStoryMediaResult

    data class Failed(val error: StoryValidationError) : PreparedStoryMediaResult
    data object SessionChanged : PreparedStoryMediaResult
}

internal class StoryStripActions(
    private val currentUserId: String,
    private val controller: StoryStripController,
    private val repository: StoryNetworkRepository,
    private val scope: CoroutineScope,
    private val mediaOps: StoryPublishMediaOps,
    private val currentOwnerUserId: () -> String? = { CurrentSession.ownerUserId() },
    private val errorMapper: (Throwable?) -> StoryValidationError = ::mapStoryError,
    private val reportStoryApi: suspend (targetId: String, reason: String, description: String?) -> Result<Unit> =
        { targetId, reason, description ->
            ModerationNetworkRepository().createReport(
                targetType = "STORY",
                targetId = targetId,
                chatId = null,
                messageId = null,
                reason = reason,
                description = description,
            ).map { }
        },
    private val reportErrorMapper: (Throwable?) -> StoryValidationError = ::mapStoryReportError,
) {
    private fun isSameSession(): Boolean = currentOwnerUserId() == currentUserId

    fun openCloseFriends() {
        if (controller.isViewerOpen) controller.isViewerPaused = true
        controller.openCloseFriendsDialog()
        val generation = controller.beginCloseFriendsLoad()
        scope.launch {
            try {
                val (friendsResult, closeFriendsResult) = coroutineScope {
                    val friendsDeferred = async { repository.listCandidateFriends() }
                    val selectedDeferred = async { repository.getCloseFriends() }
                    friendsDeferred.await() to selectedDeferred.await()
                }
                if (!isSameSession()) return@launch
                controller.applyCloseFriendsLoadResult(
                    generation = generation,
                    friendsResult = friendsResult,
                    closeFriendsResult = closeFriendsResult,
                    errorMapper = errorMapper,
                )
            } finally {
                controller.finishCloseFriendsLoad(generation)
            }
        }
    }

    fun saveCloseFriends(nextSelection: Set<String>) {
        val generation = controller.beginCloseFriendsSave() ?: return
        scope.launch {
            try {
                val result = repository.replaceCloseFriends(friendIds = nextSelection.toList())
                if (!isSameSession()) return@launch
                result.onSuccess { savedIds ->
                    controller.applyCloseFriendsSaved(generation, savedIds)
                }.onFailure { failure ->
                    controller.applyCloseFriendsSaveError(generation, errorMapper(failure))
                }
            } finally {
                controller.finishCloseFriendsSave(generation)
            }
        }
    }

    suspend fun loadViewers(storyId: String) {
        val generation = controller.beginViewersLoad(storyId) ?: return
        try {
            val result = repository.listStoryViewers(storyId = storyId)
            if (!isSameSession()) return
            result.onSuccess { snapshot ->
                controller.applyLoadedViewers(storyId, snapshot, generation = generation)
            }.onFailure { failure ->
                controller.applyViewersError(storyId, errorMapper(failure), generation = generation)
            }
        } finally {
            controller.finishViewersLoad(generation)
        }
    }

    fun markViewed(storyId: String) {
        val changed = controller.markViewed(storyId)
        if (changed) {
            scope.launch {
                repository.markViewed(storyId = storyId)
            }
        }
    }

    fun reactToStory(storyId: String, currentReaction: String?, emoji: String?) {
        if (emoji == currentReaction) return
        runViewerMutation(
            storyId = storyId,
            request = {
                if (emoji == null) {
                    repository.removeReaction(storyId = storyId)
                } else {
                    repository.setReaction(storyId = storyId, emoji = emoji)
                }
            },
            onSuccess = { serverReaction, generation ->
                controller.applyServerReaction(storyId, serverReaction, expectedGeneration = generation)
            },
        )
    }

    fun changePrivacy(storyId: String, privacy: StoryPrivacy) {
        runViewerMutation(
            storyId = storyId,
            request = { repository.updatePrivacy(storyId = storyId, privacy = privacy) },
            onSuccess = { updated, generation ->
                controller.applyServerUpdatedStory(updated, expectedGeneration = generation)
            },
        )
    }

    fun deleteStory(storyId: String) {
        runViewerMutation(
            storyId = storyId,
            request = { repository.deleteStory(storyId = storyId) },
            onSuccess = { _, generation ->
                controller.applyServerDeletedStory(storyId, expectedGeneration = generation)
            },
        )
    }

    fun reportStory(storyId: String, reason: String, description: String?) {
        val cleanReason = reason.trim()
        if (cleanReason.isEmpty()) {
            controller.closeReportDialog()
            controller.viewerError = StoryValidationError.REPORT_FAILED
            return
        }
        val generation = controller.beginReport(storyId) ?: return
        val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch {
            try {
                val result = reportStoryApi(storyId, cleanReason, cleanDescription)
                if (!isSameSession()) return@launch
                result.onSuccess {
                    controller.applyReportSuccess(storyId, generation)
                }.onFailure { failure ->
                    controller.applyReportError(storyId, reportErrorMapper(failure), generation)
                }
            } finally {
                controller.finishReport(generation)
            }
        }
    }

    fun publishTextOrImage(request: StoryDraftRequest, imageUri: String?) {
        val hasImage = !imageUri.isNullOrBlank()
        publishStory(
            request = request,
            localError = StoryPolicy.validateDraft(
                text = request.text,
                caption = request.caption,
                ttlHours = request.ttlHours,
                hasImage = hasImage,
            ),
        ) { _ ->
            if (!hasImage) {
                return@publishStory PreparedStoryMediaResult.Ready()
            }
            val encoded = mediaOps.encodeImageBase64(imageUri)
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            if (encoded.isNullOrBlank()) {
                return@publishStory PreparedStoryMediaResult.Failed(StoryValidationError.INVALID_IMAGE)
            }
            val uploadResult = repository.uploadStoryImage(base64Data = encoded)
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            val uploaded = uploadResult.getOrNull()
                ?: return@publishStory PreparedStoryMediaResult.Failed(errorMapper(uploadResult.exceptionOrNull()))
            PreparedStoryMediaResult.Ready(
                imageUrl = uploaded.imageUrl,
                rollbackRemote = { repository.deleteStoryImage(filename = uploaded.filename) },
            )
        }
    }

    fun publishVoice(request: StoryDraftRequest, voicePath: String, voiceDurationMs: Long) {
        publishStory(
            request = request,
            localError = StoryPolicy.validateDraft(
                text = request.text,
                caption = request.caption,
                ttlHours = request.ttlHours,
                hasVoice = true,
                voiceDurationMs = voiceDurationMs,
            ),
        ) { _ ->
            val encoded = mediaOps.encodeVoiceBase64(voicePath)
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            if (encoded.isNullOrBlank()) {
                return@publishStory PreparedStoryMediaResult.Failed(StoryValidationError.INVALID_VOICE)
            }
            val uploadResult = repository.uploadStoryVoice(
                base64Data = encoded,
                durationMs = voiceDurationMs,
            )
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            val uploaded = uploadResult.getOrNull()
                ?: return@publishStory PreparedStoryMediaResult.Failed(errorMapper(uploadResult.exceptionOrNull()))
            PreparedStoryMediaResult.Ready(
                voiceUrl = uploaded.voiceUrl,
                rollbackRemote = { repository.deleteStoryVoice(filename = uploaded.filename) },
                cleanupOnSuccess = { mediaOps.deleteVoiceTemp(voicePath) },
            )
        }
    }

    fun publishVideo(request: StoryDraftRequest, videoUri: String, videoDurationMs: Long) {
        publishStory(
            request = request,
            localError = StoryPolicy.validateDraft(
                text = request.text,
                caption = request.caption,
                ttlHours = request.ttlHours,
                hasVideo = true,
                videoDurationMs = videoDurationMs,
            ),
        ) { registerCleanup ->
            val copyResult = mediaOps.copyVideoToTemp(videoUri)
            val copied = copyResult.getOrNull()
            if (copied != null) {
                registerCleanup { mediaOps.deleteVideoTemp(copied) }
            }
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            if (copied == null) {
                val error = (copyResult.exceptionOrNull() as? StoryVideoDraftException)?.error
                    ?: StoryValidationError.INVALID_VIDEO
                return@publishStory PreparedStoryMediaResult.Failed(error)
            }
            val metaResult = mediaOps.readVideoMetadata(copied)
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            val metadata = metaResult.getOrNull()
            if (metadata == null) {
                val error = (metaResult.exceptionOrNull() as? StoryVideoDraftException)?.error
                    ?: StoryValidationError.INVALID_VIDEO
                return@publishStory PreparedStoryMediaResult.Failed(error)
            }
            val uploadResult = repository.uploadStoryVideo(
                file = copied,
                durationMs = metadata.durationMs,
            )
            if (!isSameSession()) return@publishStory PreparedStoryMediaResult.SessionChanged
            val uploaded = uploadResult.getOrNull()
                ?: return@publishStory PreparedStoryMediaResult.Failed(errorMapper(uploadResult.exceptionOrNull()))
            PreparedStoryMediaResult.Ready(
                videoUrl = uploaded.videoUrl,
                rollbackRemote = { repository.deleteStoryVideo(filename = uploaded.filename) },
            )
        }
    }

    suspend fun resolveVoiceFile(voiceUrl: String): Result<File> = mediaOps.resolveVoiceFile(voiceUrl)

    suspend fun resolveVideoFile(videoUrl: String): Result<File> = mediaOps.resolveVideoFile(videoUrl)

    private fun <ResultValue> runViewerMutation(
        storyId: String,
        request: suspend () -> Result<ResultValue>,
        onSuccess: (ResultValue, Int) -> Unit,
    ) {
        val generation = controller.beginViewerMutation() ?: return
        scope.launch {
            try {
                val result = request()
                if (!isSameSession()) return@launch
                result.onSuccess { value ->
                    onSuccess(value, generation)
                }.onFailure { failure ->
                    controller.applyViewerMutationError(storyId, errorMapper(failure), generation)
                }
            } finally {
                controller.finishViewerMutation(generation)
            }
        }
    }

    private fun publishStory(
        request: StoryDraftRequest,
        localError: StoryValidationError?,
        prepareMedia: suspend (registerCleanup: (suspend () -> Unit) -> Unit) -> PreparedStoryMediaResult,
    ) {
        if (controller.isPublishing) return
        if (localError != null) {
            controller.composerError = localError
            return
        }
        val generation = controller.beginPublish() ?: return
        scope.launch {
            var cleanupAlways: (suspend () -> Unit)? = null
            try {
                val prepared = prepareMedia { cleanup -> cleanupAlways = cleanup }
                val ready = when (prepared) {
                    PreparedStoryMediaResult.SessionChanged -> return@launch
                    is PreparedStoryMediaResult.Failed -> {
                        if (isSameSession()) {
                            controller.failPublish(generation, prepared.error)
                        }
                        return@launch
                    }
                    is PreparedStoryMediaResult.Ready -> prepared
                }
                val result = repository.createStory(
                    text = request.text,
                    caption = request.caption,
                    backgroundPresetId = request.backgroundPresetId,
                    privacy = request.privacy,
                    ttlHours = request.ttlHours,
                    imageUrl = ready.imageUrl,
                    voiceUrl = ready.voiceUrl,
                    videoUrl = ready.videoUrl,
                )
                if (result.isFailure && isSameSession()) {
                    withContext(NonCancellable) {
                        runBestEffort(ready.rollbackRemote)
                    }
                }
                if (!isSameSession()) return@launch
                result.onSuccess { created ->
                    controller.applyServerCreatedStory(created, expectedGeneration = generation)
                    withContext(NonCancellable) {
                        runBestEffort(ready.cleanupOnSuccess)
                    }
                }.onFailure { failure ->
                    controller.failPublish(generation, errorMapper(failure))
                }
            } finally {
                val pendingCleanup = cleanupAlways
                if (pendingCleanup != null) {
                    withContext(NonCancellable) {
                        runBestEffort(pendingCleanup)
                    }
                }
                controller.finishPublish(generation)
            }
        }
    }

    private suspend fun runBestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
}
