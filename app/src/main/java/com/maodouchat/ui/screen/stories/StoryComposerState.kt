package com.maodouchat.ui.screen.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.util.StoryVoiceCache

internal sealed interface StoryComposerMedia {
    data object None : StoryComposerMedia
    data class Image(val uri: String) : StoryComposerMedia
    data class Voice(val path: String, val durationMs: Long) : StoryComposerMedia
    data class Video(val uri: String, val durationMs: Long) : StoryComposerMedia

    val hasImage: Boolean get() = this is Image
    val hasVoice: Boolean get() = this is Voice
    val hasVideo: Boolean get() = this is Video
    val hasMedia: Boolean get() = this !is None
}

internal fun resolveInitialComposerMedia(
    imageUri: String?,
    voicePath: String?,
    voiceDurationMs: Long?,
    videoUri: String?,
    videoDurationMs: Long?,
): StoryComposerMedia = when {
    !videoUri.isNullOrBlank() && (videoDurationMs ?: 0L) > 0L ->
        StoryComposerMedia.Video(videoUri, videoDurationMs ?: 0L)
    !voicePath.isNullOrBlank() && (voiceDurationMs ?: 0L) > 0L ->
        StoryComposerMedia.Voice(voicePath, voiceDurationMs ?: 0L)
    !imageUri.isNullOrBlank() ->
        StoryComposerMedia.Image(imageUri)
    else ->
        StoryComposerMedia.None
}

internal class StoryComposerDraftState(
    initialMedia: StoryComposerMedia = StoryComposerMedia.None,
    private val deleteTempVoice: (String?) -> Unit = {},
) {
    var media by mutableStateOf(initialMedia)
        private set
    var isRecordingVoice by mutableStateOf(false)
        private set

    private var selectionGeneration = 0

    fun selectImage(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        selectionGeneration += 1
        isRecordingVoice = false
        clearPreviousVoiceIfNeeded(nextVoicePath = null)
        media = StoryComposerMedia.Image(uri)
        return true
    }

    fun removeImage() {
        if (media !is StoryComposerMedia.Image) return
        selectionGeneration += 1
        media = StoryComposerMedia.None
    }

    fun beginVideoSelection(): Int {
        selectionGeneration += 1
        return selectionGeneration
    }

    fun isSelectionActive(token: Int): Boolean = token == selectionGeneration

    fun commitVideoSelection(token: Int, uri: String?, durationMs: Long): Boolean {
        if (token != selectionGeneration || uri.isNullOrBlank() || durationMs <= 0L) return false
        isRecordingVoice = false
        clearPreviousVoiceIfNeeded(nextVoicePath = null)
        media = StoryComposerMedia.Video(uri, durationMs)
        return true
    }

    fun removeVideo() {
        if (media !is StoryComposerMedia.Video) return
        selectionGeneration += 1
        media = StoryComposerMedia.None
    }

    fun setRecording(recording: Boolean) {
        if (recording) {
            selectionGeneration += 1
        }
        isRecordingVoice = recording
    }

    fun recordVoice(path: String?, durationMs: Long): Boolean {
        if (path.isNullOrBlank() || durationMs <= 0L) return false
        selectionGeneration += 1
        isRecordingVoice = false
        clearPreviousVoiceIfNeeded(nextVoicePath = path)
        media = StoryComposerMedia.Voice(path, durationMs)
        return true
    }

    fun removeVoice() {
        val voice = media as? StoryComposerMedia.Voice ?: return
        selectionGeneration += 1
        deleteTempVoice(voice.path)
        media = StoryComposerMedia.None
    }

    fun dismiss(isPublishing: Boolean): Boolean {
        if (isPublishing) return false
        selectionGeneration += 1
        isRecordingVoice = false
        val current = media
        if (current is StoryComposerMedia.Voice) {
            deleteTempVoice(current.path)
            media = StoryComposerMedia.None
        } else if (current is StoryComposerMedia.Video) {
            media = StoryComposerMedia.None
        }
        return true
    }

    fun dispatchPublish(
        text: String,
        caption: String,
        backgroundPresetId: String,
        privacy: StoryPrivacy,
        ttlHours: Int,
        onPublishTextOrImage: (String, String, String, StoryPrivacy, Int, String?) -> Unit,
        onPublishVoice: (String, String, String, StoryPrivacy, Int, String, Long) -> Unit,
        onPublishVideo: (String, String, String, StoryPrivacy, Int, String, Long) -> Unit,
    ) {
        when (val current = media) {
            is StoryComposerMedia.Video -> onPublishVideo(
                text,
                caption,
                backgroundPresetId,
                privacy,
                ttlHours,
                current.uri,
                current.durationMs,
            )
            is StoryComposerMedia.Voice -> onPublishVoice(
                text,
                caption,
                backgroundPresetId,
                privacy,
                ttlHours,
                current.path,
                current.durationMs,
            )
            is StoryComposerMedia.Image -> onPublishTextOrImage(
                text,
                caption,
                backgroundPresetId,
                privacy,
                ttlHours,
                current.uri,
            )
            StoryComposerMedia.None -> onPublishTextOrImage(
                text,
                caption,
                backgroundPresetId,
                privacy,
                ttlHours,
                null,
            )
        }
    }

    private fun clearPreviousVoiceIfNeeded(nextVoicePath: String?) {
        val previousVoice = media as? StoryComposerMedia.Voice ?: return
        if (previousVoice.path != nextVoicePath) {
            deleteTempVoice(previousVoice.path)
        }
    }
}

@Composable
internal fun rememberStoryComposerDraftState(
    initialImageUri: String?,
    initialVoicePath: String?,
    initialVoiceDurationMs: Long?,
    initialVideoUri: String?,
    initialVideoDurationMs: Long?,
): StoryComposerDraftState {
    val context = LocalContext.current
    val saver = listSaver<StoryComposerDraftState, Any>(
        save = { state ->
            when (val current = state.media) {
                StoryComposerMedia.None -> listOf("none")
                is StoryComposerMedia.Image -> listOf("image", current.uri)
                is StoryComposerMedia.Voice -> listOf("voice", current.path, current.durationMs)
                is StoryComposerMedia.Video -> listOf("video", current.uri, current.durationMs)
            }
        },
        restore = { saved ->
            val restoredMedia = when (saved.getOrNull(0) as? String) {
                "image" -> (saved.getOrNull(1) as? String)?.let(StoryComposerMedia::Image)
                "voice" -> {
                    val path = saved.getOrNull(1) as? String
                    val durationMs = (saved.getOrNull(2) as? Long) ?: 0L
                    if (!path.isNullOrBlank() && durationMs > 0L) StoryComposerMedia.Voice(path, durationMs) else null
                }
                "video" -> {
                    val uri = saved.getOrNull(1) as? String
                    val durationMs = (saved.getOrNull(2) as? Long) ?: 0L
                    if (!uri.isNullOrBlank() && durationMs > 0L) StoryComposerMedia.Video(uri, durationMs) else null
                }
                else -> StoryComposerMedia.None
            } ?: StoryComposerMedia.None
            StoryComposerDraftState(
                initialMedia = restoredMedia,
                deleteTempVoice = { path -> StoryVoiceCache.deleteTempRecording(context, path) },
            )
        },
    )
    return rememberSaveable(
        initialImageUri,
        initialVoicePath,
        initialVoiceDurationMs,
        initialVideoUri,
        initialVideoDurationMs,
        saver = saver,
    ) {
        StoryComposerDraftState(
            initialMedia = resolveInitialComposerMedia(
                imageUri = initialImageUri,
                voicePath = initialVoicePath,
                voiceDurationMs = initialVoiceDurationMs,
                videoUri = initialVideoUri,
                videoDurationMs = initialVideoDurationMs,
            ),
            deleteTempVoice = { path -> StoryVoiceCache.deleteTempRecording(context, path) },
        )
    }
}
