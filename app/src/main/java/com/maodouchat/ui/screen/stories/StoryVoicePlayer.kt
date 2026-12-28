package com.maodouchat.ui.screen.stories

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class StoryVoicePlaybackStatus {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    COMPLETED,
    ERROR,
}

internal class StoryVoicePlayerController(
    context: Context,
    private val scope: CoroutineScope,
    private val onCompleted: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var player: MediaPlayer? = null
    private var activeSource: String? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var progressJob: Job? = null
    private var playWhenPrepared: Boolean = false
    private var resumeOnFocusGain: Boolean = false

    var status by mutableStateOf(StoryVoicePlaybackStatus.IDLE)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isPlaying: Boolean
        get() = status == StoryVoicePlaybackStatus.PLAYING

    val isError: Boolean
        get() = status == StoryVoicePlaybackStatus.ERROR

    fun load(filePath: String, durationHintMs: Long = 0L, autoPlay: Boolean = false) {
        if (filePath.isBlank()) {
            release()
            status = StoryVoicePlaybackStatus.ERROR
            return
        }
        release()
        activeSource = filePath
        durationMs = durationHintMs.coerceAtLeast(0L)
        positionMs = 0L
        playWhenPrepared = autoPlay
        status = StoryVoicePlaybackStatus.PREPARING
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            mp.setDataSource(filePath)
            mp.setOnPreparedListener { prepared ->
                if (player !== mp) {
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }
                val resolvedDuration = prepared.duration.toLong().takeIf { it > 0L } ?: durationHintMs.coerceAtLeast(0L)
                durationMs = resolvedDuration
                positionMs = 0L
                if (playWhenPrepared) {
                    startPlayback(mp)
                } else {
                    status = StoryVoicePlaybackStatus.PAUSED
                }
            }
            mp.setOnCompletionListener {
                if (player !== mp) return@setOnCompletionListener
                progressJob?.cancel()
                progressJob = null
                positionMs = durationMs
                status = StoryVoicePlaybackStatus.COMPLETED
                resumeOnFocusGain = false
                abandonAudioFocus()
                onCompleted()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (player !== mp) {
                    runCatching { mp.release() }
                    return@setOnErrorListener true
                }
                release()
                status = StoryVoicePlaybackStatus.ERROR
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            release()
            status = StoryVoicePlaybackStatus.ERROR
        }
    }

    fun togglePlayPause(fallbackPath: String? = null, durationHintMs: Long = 0L) {
        when (status) {
            StoryVoicePlaybackStatus.PLAYING -> pause()
            StoryVoicePlaybackStatus.PREPARING -> {
                playWhenPrepared = !playWhenPrepared
            }
            StoryVoicePlaybackStatus.PAUSED -> resume()
            StoryVoicePlaybackStatus.COMPLETED -> {
                val mp = player
                if (mp != null) {
                    runCatching { mp.seekTo(0) }
                    positionMs = 0L
                    startPlayback(mp)
                } else if (!fallbackPath.isNullOrBlank()) {
                    load(fallbackPath, durationHintMs = durationHintMs, autoPlay = true)
                }
            }
            StoryVoicePlaybackStatus.IDLE, StoryVoicePlaybackStatus.ERROR -> {
                val target = fallbackPath?.takeIf { it.isNotBlank() } ?: activeSource
                if (!target.isNullOrBlank()) {
                    load(target, durationHintMs = durationHintMs, autoPlay = true)
                }
            }
        }
    }

    fun pause() {
        resumeOnFocusGain = false
        if (status == StoryVoicePlaybackStatus.PREPARING) {
            playWhenPrepared = false
            return
        }
        val mp = player ?: return
        if (status != StoryVoicePlaybackStatus.PLAYING) return
        progressJob?.cancel()
        progressJob = null
        val current = runCatching { mp.currentPosition.toLong() }.getOrNull()
        if (current != null && current >= 0L) {
            positionMs = current.coerceAtMost(durationMs.coerceAtLeast(current))
        }
        runCatching {
            if (mp.isPlaying) mp.pause()
        }.onFailure {
            release()
            status = StoryVoicePlaybackStatus.ERROR
            return
        }
        abandonAudioFocus()
        status = StoryVoicePlaybackStatus.PAUSED
    }

    fun resume() {
        if (status == StoryVoicePlaybackStatus.PREPARING) {
            playWhenPrepared = true
            return
        }
        val mp = player ?: return
        if (status == StoryVoicePlaybackStatus.PAUSED) {
            startPlayback(mp)
        }
    }

    fun release() {
        progressJob?.cancel()
        progressJob = null
        val currentPlayer = player
        player = null
        activeSource = null
        playWhenPrepared = false
        resumeOnFocusGain = false
        if (currentPlayer != null) {
            runCatching {
                if (currentPlayer.isPlaying) currentPlayer.stop()
            }
            runCatching { currentPlayer.release() }
        }
        abandonAudioFocus()
        positionMs = 0L
        durationMs = 0L
        status = StoryVoicePlaybackStatus.IDLE
    }

    private fun startPlayback(mp: MediaPlayer) {
        requestAudioFocus()
        val started = runCatching { mp.start() }.isSuccess
        if (!started) {
            release()
            status = StoryVoicePlaybackStatus.ERROR
            return
        }
        status = StoryVoicePlaybackStatus.PLAYING
        startProgressLoop(mp)
    }

    private fun startProgressLoop(mp: MediaPlayer) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && player === mp && status == StoryVoicePlaybackStatus.PLAYING) {
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(-1L)
                if (pos >= 0L) {
                    positionMs = if (durationMs > 0L) pos.coerceIn(0L, durationMs) else pos
                }
                delay(STORY_TICK_MS)
            }
        }
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    -> {
                        if (status == StoryVoicePlaybackStatus.PLAYING) {
                            resumeOnFocusGain = true
                            pauseInternalForFocus()
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        if (resumeOnFocusGain && status == StoryVoicePlaybackStatus.PAUSED) {
                            resumeOnFocusGain = false
                            player?.let(::startPlayback)
                        }
                    }
                }
            }
            .build()
        manager.requestAudioFocus(request)
        audioFocusRequest = request
    }

    private fun pauseInternalForFocus() {
        val mp = player ?: return
        progressJob?.cancel()
        progressJob = null
        runCatching { if (mp.isPlaying) mp.pause() }
        status = StoryVoicePlaybackStatus.PAUSED
    }

    private fun abandonAudioFocus() {
        val manager = audioManager ?: return
        val request = audioFocusRequest ?: return
        audioFocusRequest = null
        runCatching { manager.abandonAudioFocusRequest(request) }
    }
}

@Composable
internal fun rememberStoryVoicePlayer(
    onCompleted: () -> Unit = {},
): StoryVoicePlayerController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnCompleted by rememberUpdatedState(onCompleted)
    val controller = remember(context) {
        StoryVoicePlayerController(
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
