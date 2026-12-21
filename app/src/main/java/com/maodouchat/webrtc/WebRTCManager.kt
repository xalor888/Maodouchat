package com.maodouchat.webrtc

import android.content.Context
import androidx.core.content.ContextCompat
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.CallIceServer
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.GroupPeerConnectionState
import com.maodouchat.domain.calls.WebRTCException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.PeerConnectionFactory
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer

class WebRTCManager(
    context: Context,
    initialIceServers: List<CallIceServer> = CallIceServer.defaultStun()
) {

    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val audioController = CallAudioController(appContext)

    private val _callState = MutableStateFlow(CallState.IDLE)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _callType = MutableStateFlow(CallType.AUDIO)
    val callType: StateFlow<CallType> = _callType.asStateFlow()

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    @Volatile private var released = false

    // 由 UI 层设置的渲染器 — WebRTCManager 负责在 onTrack 时添加 sink
    var localRenderer: SurfaceViewRenderer? = null
    var remoteRenderer: SurfaceViewRenderer? = null

    // 回调：ICE 连接状态变化时通知 CallViewModel
    var onIceConnectionDisconnected: (() -> Unit)? = null

    /** ICE 短暂断连后自动恢复时回调，调用方应撤销"重连中"提示 */
    var onIceConnectionRecovered: (() -> Unit)? = null

    /** ICE 已进入不可恢复的 FAILED 状态。 */
    var onIceConnectionFailed: (() -> Unit)? = null

    /** Available output devices or the selected route changed during a call. */
    var onAudioRoutesChanged: ((Set<CallAudioRoute>, CallAudioRoute) -> Unit)? = null

    var onAudioFocusLost: (() -> Unit)? = null

    var onOperationError: ((String?, String) -> Unit)? = null

    var onGroupPeerStateChanged: ((String, GroupPeerConnectionState) -> Unit)? = null
    var onGroupPeerVideoChanged: ((String, Boolean) -> Unit)? = null

    private val mediaController = WebRTCMediaController(
        appContext = appContext,
        audioController = audioController,
        peerConnectionFactory = { peerConnectionFactory },
        eglContext = { eglBase?.eglBaseContext },
        localRenderer = { localRenderer },
        isReleased = { released },
        onAudioRoutesChanged = { onAudioRoutesChanged },
        onAudioFocusLost = { onAudioFocusLost },
    )

    private val peerController = WebRTCPeerController(
        appContext = appContext,
        mainExecutor = mainExecutor,
        lock = this,
        initialIceServers = initialIceServers,
        mediaController = mediaController,
        peerConnectionFactory = { peerConnectionFactory },
        callState = _callState,
        callType = _callType,
        remoteRenderer = { remoteRenderer },
        isReleased = { released },
        ensureNotReleased = ::ensureNotReleased,
        initialize = ::initialize,
        checkNoActiveCall = ::checkNoActiveCall,
        cleanupCallResources = ::cleanupCallResources,
        reportOperationError = ::reportOperationError,
        onIceConnectionDisconnected = { onIceConnectionDisconnected },
        onIceConnectionRecovered = { onIceConnectionRecovered },
        onIceConnectionFailed = { onIceConnectionFailed },
    )

    private val groupCallController = WebRTCGroupCallController(
        mainExecutor = mainExecutor,
        lock = this,
        mediaController = mediaController,
        peerController = peerController,
        peerConnectionFactory = { peerConnectionFactory },
        isReleased = { released },
        ensureNotReleased = ::ensureNotReleased,
        initialize = ::initialize,
        cleanupUnusedGroupMedia = ::cleanupUnusedGroupMedia,
        reportOperationError = ::reportOperationError,
        onGroupPeerStateChanged = { onGroupPeerStateChanged },
        onGroupPeerVideoChanged = { onGroupPeerVideoChanged },
    )

    // 渲染器 attach/detach 一族的载体：委托层保持 @Synchronized，
    // 与 onTrack 的 synchronized(this@WebRTCManager) 是同一把锁。
    private val rendererController = WebRTCRendererController(
        eglContext = { eglBase?.eglBaseContext },
        released = { released },
        getLocalRenderer = { localRenderer },
        setLocalRenderer = { localRenderer = it },
        localVideoTrack = { mediaController.localVideoTrack },
        getRemoteRenderer = { remoteRenderer },
        setRemoteRenderer = { remoteRenderer = it },
        remoteVideoTrack = { peerController.remoteVideoTrack },
        groupRemoteRenderers = groupCallController.groupRemoteRenderers,
        groupRemoteVideoTracks = groupCallController.groupRemoteVideoTracks,
    )

    // 连接统计采样簇（WebRTCConnectionStatsSnapshot + WebRTCConnectionStatsCollector）抽到 WebRTCConnectionStats.kt。
    private val statsCollector = WebRTCConnectionStatsCollector(
        directConnection = { peerController.peerConnection },
        groupConnections = { groupCallController.connections() },
        isReleased = { released },
    )

    init {
        mediaController.bindAudioListeners()
    }

    fun refreshIceServers(servers: List<CallIceServer>) {
        val freshConfig = peerController.refreshIceServers(servers)
        groupCallController.applyIceConfiguration(freshConfig)
    }

    fun currentIceServers(): List<CallIceServer> = peerController.currentIceServers()

    // Bug #21: ICE 断连宽限期 — 网络切换(WiFi→4G)时 ICE 会短暂 DISCONNECTED 然后自动恢复
    // 不应立即终止通话，而是等待 grace period 后再通知断连

    fun setOnRemoteStreamListener(listener: (MediaStream) -> Unit) =
        peerController.setOnRemoteStreamListener(listener)

    /**
     * 初始化 WebRTC 引擎
     */
    @Synchronized
    @Suppress("UnsafeDynamicallyLoadedCode") fun initialize() {
        ensureNotReleased()
        if (peerConnectionFactory != null) return

        val base = EglBase.create()
        try {
            // 默认加载器走 System.loadLibrary（按库名），与旧版缓存/下载路径的
            // System.load（按绝对路径）被 linker 视为两次独立 dlopen → JNI_OnLoad 重复执行，
            // 原生层 Check failed: !g_jvm 直接 SIGABRT 闪退。
            // 仅在 WebRtcNativeLibraryLoader 实际通过路径加载时复用同一绝对路径；
            // 内置库已由 System.loadLibrary 加载时同样走按名加载，避免升级用户命中残留旧缓存文件。
            val loadedFilePath = com.maodouchat.call.WebRtcNativeLibraryLoader.loadedFilePath()
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .setNativeLibraryLoader { libName ->
                        if (loadedFilePath != null) {
                            runCatching { System.load(loadedFilePath) }.isSuccess
                        } else {
                            try {
                                System.loadLibrary(libName)
                                true
                            } catch (_: UnsatisfiedLinkError) {
                                false
                            }
                        }
                    }
                    .createInitializationOptions()
            )
            val factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(base.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(base.eglBaseContext))
                .createPeerConnectionFactory()
            eglBase = base
            peerConnectionFactory = factory
        } catch (error: Throwable) {
            runCatching { base.release() }
            throw error
        }
    }

    /**
     * 发起通话
     *
     * @param type 通话类型
     * @param onIceCandidate ICE 候选回调（用于信令）
     * @param onOfferCreated Offer SDP 回调（用于信令）
     */
    @Synchronized
    fun startCall(
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onOfferCreated: (SessionDescription) -> Unit
    ) = peerController.startCall(type, onIceCandidate, onOfferCreated)

    /**
     * 接听来电
     *
     * @param remoteOfferSdp 对方的 Offer SDP
     * @param onAnswerCreated Answer SDP 回调（用于信令）
     */
    @Synchronized
    fun answerCall(
        remoteOfferSdp: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onAnswerCreated: (SessionDescription) -> Unit
    ) = peerController.answerCall(remoteOfferSdp, type, onIceCandidate, onAnswerCreated)

    /**
     * 处理对方的 Answer SDP
     */
    fun handleAnswer(sdp: String) = peerController.handleAnswer(sdp)

    /**
     * 添加 ICE 候选
     */
    fun addIceCandidate(candidate: IceCandidate) = peerController.addIceCandidate(candidate)

    /**
     * 挂断通话
     */
    @Synchronized
    fun hangUp() {
        cleanupCallResources()
        _callState.value = CallState.DISCONNECTED
    }

    fun switchCamera() = mediaController.switchCamera()

    /**
     * 静音/取消静音
     */
    fun toggleMute(muted: Boolean) = mediaController.toggleMute(muted)

    fun selectAudioRoute(route: CallAudioRoute): Boolean = mediaController.selectAudioRoute(route)

    /** 1:1 ICE FAILED / 弱网：由 CallViewModel 按 iceReconnectAction 预算调用。 */
    fun restartIce() = peerController.restartIce()

    /**
     * 开关摄像头
     */
    fun toggleVideo(enabled: Boolean) = mediaController.toggleVideo(enabled)

    // 渲染器 attach/detach 一族搬入 WebRTCRendererController；委托层保持 @Synchronized，
    // 与 onTrack 的 synchronized(this@WebRTCManager) 是同一把锁。
    @Synchronized
    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) =
        rendererController.attachRemoteRenderer(renderer)

    @Synchronized
    fun attachLocalRenderer(renderer: SurfaceViewRenderer) =
        rendererController.attachLocalRenderer(renderer)

    @Synchronized
    fun detachRemoteRenderer(renderer: SurfaceViewRenderer) =
        rendererController.detachRemoteRenderer(renderer)

    @Synchronized
    fun detachLocalRenderer(renderer: SurfaceViewRenderer) =
        rendererController.detachLocalRenderer(renderer)

    @Synchronized
    fun attachGroupRemoteRenderer(peerUserId: String, renderer: SurfaceViewRenderer) =
        rendererController.attachGroupRemoteRenderer(peerUserId, renderer)

    @Synchronized
    fun detachGroupRemoteRenderer(peerUserId: String, renderer: SurfaceViewRenderer) =
        rendererController.detachGroupRemoteRenderer(peerUserId, renderer)

    @Synchronized
    fun releaseRenderers() = rendererController.releaseRenderers()

    /**
     * 释放所有资源
     */
    @Synchronized
    fun release() {
        if (released) return
        released = true
        onIceConnectionDisconnected = null
        onIceConnectionRecovered = null
        onIceConnectionFailed = null
        onAudioRoutesChanged = null
        onAudioFocusLost = null
        onOperationError = null
        onGroupPeerStateChanged = null
        onGroupPeerVideoChanged = null
        peerController.clearCallbacks()
        mediaController.clearAudioListeners()
        cleanupCallResources()
        runCatching { peerConnectionFactory?.dispose() }
        peerConnectionFactory = null
        runCatching { eglBase?.release() }
        eglBase = null
        statsCollector.reset()
        _callState.value = CallState.DISCONNECTED
    }

    /**
     * 群通话：给指定对端创建一个 PeerConnection
     */
    @Synchronized
    fun startGroupCallToPeer(
        peerUserId: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onOfferCreated: (SessionDescription) -> Unit
    ) = groupCallController.startGroupCallToPeer(peerUserId, type, onIceCandidate, onOfferCreated)

    /** 群通话：处理收到的 Answer */
    fun handleGroupAnswer(peerUserId: String, sdp: String) =
        groupCallController.handleGroupAnswer(peerUserId, sdp)

    /** 群通话：处理收到的 Offer 并应答（主动加入方） */
    @Synchronized
    fun acceptGroupOffer(
        peerUserId: String,
        remoteOfferSdp: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onAnswerCreated: (SessionDescription) -> Unit
    ) = groupCallController.acceptGroupOffer(peerUserId, remoteOfferSdp, type, onIceCandidate, onAnswerCreated)

    /**
     * 群通话：把 ICE 候选发给对应对端
     */
    fun addGroupIceCandidate(peerUserId: String, candidate: IceCandidate) =
        groupCallController.addGroupIceCandidate(peerUserId, candidate)

    fun hasGroupPeer(peerUserId: String): Boolean = groupCallController.hasGroupPeer(peerUserId)

    fun groupPeerCount(): Int = groupCallController.groupPeerCount()

    /** 群通话：关闭与某对端的连接 */
    @Synchronized
    fun removeGroupPeer(peerUserId: String) = groupCallController.removeGroupPeer(peerUserId)

    private fun ensureNotReleased() {
        if (released) throw WebRTCException("WebRTC manager already released")
    }

    private fun checkNoActiveCall() {
        check(
            !peerController.hasActiveConnection() &&
                groupCallController.isEmpty() &&
                mediaController.hasNoLocalMedia()
        ) { "call already active" }
    }

    private fun cleanupUnusedGroupMedia() {
        if (!peerController.hasActiveConnection() && groupCallController.isEmpty()) cleanupCallResources()
    }

    private fun cleanupCallResources() {
        if (!peerController.invalidateDirectSessionIfCurrent()) return
        groupCallController.clearSessions()
        releaseRenderers()

        val directConnection = peerController.takeDirectConnection()
        val groupConnections = groupCallController.takeConnectionsAndClear()
        peerController.clearRemoteStateAndDisposeStream()
        runCatching { directConnection?.dispose() }
        groupConnections.forEach { connection -> runCatching { connection.dispose() } }

        mediaController.disposeLocalMedia()
        peerController.clearIceCandidateCallback()
        statsCollector.reset()
    }

    private fun reportOperationError(peerUserId: String?, detail: String) {
        if (released) return
        android.util.Log.w("WebRTC", detail)
        invokeWebRtcCallbackSafely { onOperationError?.invoke(peerUserId, detail) }
    }

    /** 当前主链路的连接统计快照。实现见 [WebRTCConnectionStatsCollector]。 */
    fun getConnectionStatsSnapshot(): WebRTCConnectionStatsSnapshot? =
        statsCollector.getConnectionStatsSnapshot()
}
