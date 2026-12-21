package com.maodouchat.webrtc

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.WebRTCException
import com.maodouchat.domain.calls.standardAudioConstraints
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * 本地媒体控制器：负责音视频采集/轨道创建、音频路由与焦点监听、静音/摄像头开关及本地媒体资源释放。
 *
 * 从 `WebRTCManager` 拆分而来；锁由 `WebRTCManager` 统一持有（调用方按原契约加锁）。
 */
internal class WebRTCMediaController(
    private val appContext: Context,
    private val audioController: CallAudioController,
    private val peerConnectionFactory: () -> PeerConnectionFactory?,
    private val eglContext: () -> EglBase.Context?,
    private val localRenderer: () -> SurfaceViewRenderer?,
    private val isReleased: () -> Boolean,
    private val onAudioRoutesChanged: () -> ((Set<CallAudioRoute>, CallAudioRoute) -> Unit)?,
    private val onAudioFocusLost: () -> (() -> Unit)?,
) {
    private var localAudioSource: AudioSource? = null

    // 焦点/信令回调线程读取，须 @Volatile 保证可见性（清理路径在锁内置空）
    @Volatile
    private var localAudioTrack: AudioTrack? = null

    @Volatile
    private var userMuted = false

    private var localVideoSource: VideoSource? = null
    internal var localVideoTrack: VideoTrack? = null
        private set
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    internal fun bindAudioListeners() {
        audioController.setOnRoutesChangedListener { available, selected ->
            onAudioRoutesChanged()?.invoke(available, selected)
        }
        audioController.setOnAudioFocusChangedListener { granted ->
            // 焦点回调跑在音频系统线程，released 后不得触碰已销毁的本地音轨
            if (isReleased()) return@setOnAudioFocusChangedListener
            runCatching { localAudioTrack?.setEnabled(granted && !userMuted) }
            if (!granted) onAudioFocusLost()?.invoke()
        }
    }

    internal fun clearAudioListeners() {
        audioController.setOnRoutesChangedListener(null)
        audioController.setOnAudioFocusChangedListener(null)
    }

    internal fun startAudio(type: CallType) {
        audioController.start(type)
    }

    internal fun stopAudio() {
        audioController.stop()
    }

    internal fun currentAudioTrack(): AudioTrack? = localAudioTrack

    internal fun hasNoLocalMedia(): Boolean =
        localAudioTrack == null &&
            localAudioSource == null &&
            localVideoTrack == null &&
            localVideoSource == null &&
            videoCapturer == null &&
            surfaceTextureHelper == null

    internal fun switchCamera() {
        (videoCapturer as? CameraVideoCapturer)?.switchCamera(
            object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                    // 切换成功：UI 状态由 CameraX/本地状态维护，此处无需动作
                }

                override fun onCameraSwitchError(error: String?) {
                    android.util.Log.w("WebRTCManager", "switchCamera failed: $error")
                }
            }
        )
    }

    /**
     * 静音/取消静音
     */
    internal fun toggleMute(muted: Boolean) {
        userMuted = muted
        localAudioTrack?.setEnabled(!muted)
    }

    internal fun selectAudioRoute(route: CallAudioRoute): Boolean = audioController.selectRoute(route)

    /**
     * 开关摄像头
     */
    internal fun toggleVideo(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
    }

    internal fun ensureLocalMedia(type: CallType): Boolean {
        // 与直连路径（createPeerConnection 显式检查）一致的权限预检：
        // 群 mesh 此前缺检查，权限缺失时静默返回 null 且无权限类提示，通话中撤销权限直接哑掉
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw WebRTCException("microphone_permission_required")
        }
        if (type == CallType.VIDEO &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw WebRTCException("camera_permission_required")
        }
        audioController.start(type)
        if (localAudioTrack == null) {
            val created = createLocalAudioTrack("AUDIO_TRACK")
            if (created == null) {
                // 本地音轨创建失败时回滚刚获取的音频焦点/通话模式，调用方
                // cleanupUnusedGroupMedia 只在无对端连接时清理，已有对端时焦点泄漏到进程结束
                audioController.stop()
                return false
            }
        }
        if (type == CallType.VIDEO && localVideoTrack == null) {
            val track = createLocalVideoTrack("VIDEO_TRACK") ?: return false
            track.setEnabled(true)
        }
        return true
    }

    internal fun addVideoTrack(connection: PeerConnection?): Boolean {
        val track = createLocalVideoTrack("localVideo") ?: return false
        return runCatching {
            connection?.addTrack(track, listOf("ARDAMS")) ?: error("peer connection unavailable")
        }.isSuccess
    }

    internal fun createLocalAudioTrack(trackId: String): AudioTrack? {
        val factory = peerConnectionFactory() ?: return null
        val source = runCatching { factory.createAudioSource(createAudioConstraints()) }.getOrNull() ?: return null
        val track = runCatching { factory.createAudioTrack(trackId, source) }.getOrNull() ?: run {
            runCatching { source.dispose() }
            return null
        }
        localAudioSource = source
        localAudioTrack = track
        track.setEnabled(!userMuted)
        return track
    }

    internal fun createLocalVideoTrack(trackId: String): VideoTrack? {
        val factory = peerConnectionFactory() ?: return null
        val eglContext = eglContext() ?: return null
        val capturer = createCameraCapturer() ?: return null
        val textureHelper = runCatching { SurfaceTextureHelper.create("CaptureThread", eglContext) }.getOrNull() ?: run {
            runCatching { capturer.dispose() }
            return null
        }
        val videoSource = runCatching { factory.createVideoSource(capturer.isScreencast) }.getOrNull() ?: run {
            runCatching { capturer.dispose() }
            runCatching { textureHelper.dispose() }
            return null
        }

        val captureStarted = runCatching {
            capturer.initialize(textureHelper, appContext, videoSource.capturerObserver)
            capturer.startCapture(1280, 720, 30)
        }.isSuccess
        if (!captureStarted) {
            disposeVideoResources(null, videoSource, capturer, textureHelper)
            return null
        }

        val track = runCatching { factory.createVideoTrack(trackId, videoSource) }.getOrNull()
        if (track == null) {
            disposeVideoResources(null, videoSource, capturer, textureHelper)
            return null
        }
        localVideoTrack = track
        localVideoSource = videoSource
        videoCapturer = capturer
        surfaceTextureHelper = textureHelper
        localRenderer()?.let { renderer -> runCatching { track.addSink(renderer) } }
        return track
    }

    internal fun disposeLocalMedia() {
        val audioTrack = localAudioTrack
        localAudioTrack = null
        val audioSource = localAudioSource
        localAudioSource = null
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }

        val videoTrack = localVideoTrack
        localVideoTrack = null
        val videoSource = localVideoSource
        localVideoSource = null
        val capturer = videoCapturer
        videoCapturer = null
        val textureHelper = surfaceTextureHelper
        surfaceTextureHelper = null
        disposeVideoResources(videoTrack, videoSource, capturer, textureHelper)

        audioController.stop()
        userMuted = false
    }

    private fun disposeVideoResources(
        track: VideoTrack?,
        source: VideoSource?,
        capturer: VideoCapturer?,
        textureHelper: SurfaceTextureHelper?
    ) {
        runCatching { capturer?.stopCapture() }
        runCatching { track?.dispose() }
        runCatching { source?.dispose() }
        runCatching { capturer?.dispose() }
        runCatching { textureHelper?.dispose() }
    }

    /** 标准音频约束：回声消除 + 自动增益 + 噪声抑制（使用标准名称，非已废弃的 goog* 前缀）。 */
    private fun createAudioConstraints(): MediaConstraints = MediaConstraints().apply {
        standardAudioConstraints().forEach { (key, value) ->
            mandatory.add(MediaConstraints.KeyValuePair(key, value))
        }
    }

    private fun createCameraCapturer(): VideoCapturer? {
        val enumerator = Camera2Enumerator(appContext)
        for (deviceName in enumerator.deviceNames) {
            if (enumerator.isFrontFacing(deviceName)) {
                return enumerator.createCapturer(deviceName, null)
            }
        }
        for (deviceName in enumerator.deviceNames) {
            if (!enumerator.isFrontFacing(deviceName)) {
                return enumerator.createCapturer(deviceName, null)
            }
        }
        return null
    }
}

internal fun buildOfferReceiveConstraints(type: CallType): MediaConstraints = MediaConstraints().apply {
    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
    if (type == CallType.VIDEO) {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
    }
}

internal inline fun invokeWebRtcCallbackSafely(callback: () -> Unit) {
    runCatching(callback).onFailure { error ->
        android.util.Log.w("WebRTC", "call callback failed", error)
    }
}
