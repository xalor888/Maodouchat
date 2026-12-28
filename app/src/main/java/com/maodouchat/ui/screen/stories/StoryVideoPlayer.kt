package com.maodouchat.ui.screen.stories

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

internal enum class StoryVideoPlaybackStatus {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    COMPLETED,
    ERROR,
}

internal class StoryVideoPlayerController(
    context: Context,
    private val scope: CoroutineScope,
    private val onCompleted: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var videoView: VideoView? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeSource: String? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var progressJob: Job? = null
    private var playWhenPrepared: Boolean = false
    private var resumeOnFocusGain: Boolean = false

    var status by mutableStateOf(StoryVideoPlaybackStatus.IDLE)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var isMuted by mutableStateOf(false)
        private set

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isPlaying: Boolean
        get() = status == StoryVideoPlaybackStatus.PLAYING

    val isError: Boolean
        get() = status == StoryVideoPlaybackStatus.ERROR

    fun attachAndLoad(
        view: VideoView,
        filePath: String,
        durationHintMs: Long = 0L,
        autoPlay: Boolean = true,
    ) {
        if (videoView === view && activeSource == filePath && status != StoryVideoPlaybackStatus.IDLE) {
            return
        }
        release()
        if (filePath.isBlank()) {
            status = StoryVideoPlaybackStatus.ERROR
            return
        }
        videoView = view
        activeSource = filePath
        durationMs = durationHintMs.coerceAtLeast(0L)
        positionMs = 0L
        playWhenPrepared = autoPlay
        status = StoryVideoPlaybackStatus.PREPARING
        try {
            view.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
            view.setOnPreparedListener { prepared ->
                if (videoView !== view || activeSource != filePath) return@setOnPreparedListener
                mediaPlayer = prepared
                applyVolume(prepared)
                val resolvedDuration = prepared.duration.toLong().takeIf { it > 0L } ?: durationHintMs.coerceAtLeast(0L)
                durationMs = resolvedDuration
                positionMs = 0L
                if (playWhenPrepared) {
                    startPlayback(view)
                } else {
                    runCatching { view.seekTo(1) }
                    status = StoryVideoPlaybackStatus.PAUSED
                }
            }
            view.setOnCompletionListener {
                if (videoView !== view || activeSource != filePath) return@setOnCompletionListener
                progressJob?.cancel()
                progressJob = null
                positionMs = durationMs
                status = StoryVideoPlaybackStatus.COMPLETED
                resumeOnFocusGain = false
                abandonAudioFocus()
                onCompleted()
            }
            view.setOnErrorListener { _, _, _ ->
                if (videoView !== view || activeSource != filePath) return@setOnErrorListener true
                release()
                status = StoryVideoPlaybackStatus.ERROR
                true
            }
            view.setVideoURI(File(filePath).toUri())
        } catch (_: Exception) {
            release()
            status = StoryVideoPlaybackStatus.ERROR
        }
    }

    fun detachView(view: VideoView) {
        if (videoView === view) {
            release()
        }
    }

    fun pause() {
        resumeOnFocusGain = false
        if (status == StoryVideoPlaybackStatus.PREPARING) {
            playWhenPrepared = false
            return
        }
        val view = videoView ?: return
        if (status != StoryVideoPlaybackStatus.PLAYING) return
        progressJob?.cancel()
        progressJob = null
        val current = runCatching { view.currentPosition.toLong() }.getOrNull()
        if (current != null && current >= 0L) {
            positionMs = current.coerceAtMost(durationMs.coerceAtLeast(current))
        }
        runCatching {
            if (view.isPlaying) view.pause()
        }.onFailure {
            release()
            status = StoryVideoPlaybackStatus.ERROR
            return
        }
        abandonAudioFocus()
        status = StoryVideoPlaybackStatus.PAUSED
    }

    fun resume() {
        if (status == StoryVideoPlaybackStatus.PREPARING) {
            playWhenPrepared = true
            return
        }
        val view = videoView ?: return
        if (status == StoryVideoPlaybackStatus.PAUSED) {
            startPlayback(view)
        } else if (status == StoryVideoPlaybackStatus.COMPLETED) {
            runCatching { view.seekTo(0) }
            positionMs = 0L
            startPlayback(view)
        }
    }

    fun toggleMute() {
        isMuted = !isMuted
        mediaPlayer?.let(::applyVolume)
        if (isMuted) {
            abandonAudioFocus()
        } else if (status == StoryVideoPlaybackStatus.PLAYING) {
            requestAudioFocus()
        }
    }

    fun release() {
        progressJob?.cancel()
        progressJob = null
        val currentView = videoView
        videoView = null
        mediaPlayer = null
        activeSource = null
        playWhenPrepared = false
        resumeOnFocusGain = false
        if (currentView != null) {
            runCatching { currentView.setOnPreparedListener(null) }
            runCatching { currentView.setOnCompletionListener(null) }
            runCatching { currentView.setOnErrorListener(null) }
            runCatching { currentView.stopPlayback() }
        }
        abandonAudioFocus()
        positionMs = 0L
        durationMs = 0L
        status = StoryVideoPlaybackStatus.IDLE
    }

    private fun applyVolume(mp: MediaPlayer) {
        val level = if (isMuted) 0f else 1f
        runCatching { mp.setVolume(level, level) }
    }

    private fun startPlayback(view: VideoView) {
        if (!isMuted) {
            requestAudioFocus()
        }
        val started = runCatching { view.start() }.isSuccess
        if (!started) {
            release()
            status = StoryVideoPlaybackStatus.ERROR
            return
        }
        status = StoryVideoPlaybackStatus.PLAYING
        startProgressLoop(view)
    }

    private fun startProgressLoop(view: VideoView) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && videoView === view && status == StoryVideoPlaybackStatus.PLAYING) {
                val pos = runCatching { view.currentPosition.toLong() }.getOrDefault(-1L)
                if (pos >= 0L) {
                    positionMs = if (durationMs > 0L) pos.coerceIn(0L, durationMs) else pos
                }
                delay(STORY_TICK_MS)
            }
        }
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        if (audioFocusRequest != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    -> {
                        if (status == StoryVideoPlaybackStatus.PLAYING) {
                            resumeOnFocusGain = true
                            pauseInternalForFocus()
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        if (resumeOnFocusGain && status == StoryVideoPlaybackStatus.PAUSED) {
                            resumeOnFocusGain = false
                            videoView?.let(::startPlayback)
                        }
                    }
                }
            }
            .build()
        manager.requestAudioFocus(request)
        audioFocusRequest = request
    }

    private fun pauseInternalForFocus() {
        val view = videoView ?: return
        progressJob?.cancel()
        progressJob = null
        runCatching { if (view.isPlaying) view.pause() }
        status = StoryVideoPlaybackStatus.PAUSED
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        val request = audioFocusRequest ?: return
        audioFocusRequest = null
        runCatching { manager.abandonAudioFocusRequest(request) }
    }
}

@Composable
internal fun rememberStoryVideoPlayer(
    onCompleted: () -> Unit = {},
): StoryVideoPlayerController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnCompleted by rememberUpdatedState(onCompleted)
    val controller = remember(context) {
        StoryVideoPlayerController(
            context = context,
            scope = scope,
            onCompleted = { latestOnCompleted() },
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}

@Composable
internal fun BoxScope.StoryViewerVideoBackdrop(
    videoFile: File,
    durationHintMs: Long,
    autoPlay: Boolean,
    controller: StoryVideoPlayerController,
) {
    val filePath = videoFile.absolutePath
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).also { view ->
                controller.attachAndLoad(
                    view = view,
                    filePath = filePath,
                    durationHintMs = durationHintMs,
                    autoPlay = autoPlay,
                )
            }
        },
        update = { view ->
            controller.attachAndLoad(
                view = view,
                filePath = filePath,
                durationHintMs = durationHintMs,
                autoPlay = autoPlay,
            )
        },
        onRelease = { view ->
            controller.detachView(view)
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag("storyViewerVideo"),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.28f)
            .align(Alignment.TopCenter)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                ),
            ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.28f)
            .align(Alignment.BottomCenter)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                ),
            ),
    )
}

@Composable
internal fun BoxScope.StoryViewerVideoContent(
    story: Story,
    videoLoadState: StoryVideoLoadState,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onRetryVideo: () -> Unit,
) {
    when (videoLoadState) {
        StoryVideoLoadState.LOADING -> {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .testTag("storyViewerVideoLoading"),
            )
        }
        StoryVideoLoadState.ERROR -> {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = MaodouDesign.Spacing.xl)
                    .testTag("storyViewerVideoError"),
            ) {
                Text(
                    text = stringResource(R.string.story_video_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                TextButton(onClick = onRetryVideo) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                    )
                    Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                    Text(
                        text = stringResource(R.string.story_video_retry),
                        color = Color.White,
                    )
                }
            }
        }
        StoryVideoLoadState.READY -> {
            if (story.text.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(MaodouDesign.Radius.card),
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = MaodouDesign.Spacing.xl),
                ) {
                    Text(
                        text = story.text,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.md,
                            vertical = MaodouDesign.Spacing.sm,
                        ),
                    )
                }
            }
            IconButton(
                onClick = onToggleMute,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = MaodouDesign.Spacing.bottomBarClearance, end = MaodouDesign.Spacing.lg)
                    .size(MaodouDesign.Story.viewerButtonSize)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .testTag("storyViewerVideoMuteToggle"),
            ) {
                Icon(
                    imageVector = if (isMuted) {
                        Icons.AutoMirrored.Outlined.VolumeOff
                    } else {
                        Icons.AutoMirrored.Outlined.VolumeUp
                    },
                    contentDescription = stringResource(
                        if (isMuted) R.string.story_video_unmute_cd else R.string.story_video_mute_cd,
                    ),
                    tint = Color.White,
                )
            }
        }
    }
}
