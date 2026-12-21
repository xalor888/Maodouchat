package com.maodouchat.webrtc

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallIceServer
import com.maodouchat.domain.calls.CallSessionGate
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.WebRTCException
import com.maodouchat.domain.calls.resolveIceServers
import kotlinx.coroutines.flow.MutableStateFlow
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 直连 PeerConnection 与 ICE 配置控制器：负责 ICE 服务器热更新、直连呼叫/应答/SDP/候选处理、
 * 远端视频轨道缓存与合成流、以及直连会话门禁与错误上报。
 *
 * 从 `WebRTCManager` 拆分而来；锁与 [WebRTCManager] 共用同一个监视器（`lock`）。
 */
internal class WebRTCPeerController(
    private val appContext: Context,
    private val mainExecutor: Executor,
    private val lock: Any,
    initialIceServers: List<CallIceServer>,
    private val mediaController: WebRTCMediaController,
    private val peerConnectionFactory: () -> PeerConnectionFactory?,
    private val callState: MutableStateFlow<CallState>,
    private val callType: MutableStateFlow<CallType>,
    private val remoteRenderer: () -> SurfaceViewRenderer?,
    private val isReleased: () -> Boolean,
    private val ensureNotReleased: () -> Unit,
    private val initialize: () -> Unit,
    private val checkNoActiveCall: () -> Unit,
    private val cleanupCallResources: () -> Unit,
    private val reportOperationError: (String?, String) -> Unit,
    private val onIceConnectionDisconnected: () -> (() -> Unit)?,
    private val onIceConnectionRecovered: () -> (() -> Unit)?,
    private val onIceConnectionFailed: () -> (() -> Unit)?,
) {
    // ICE 服务器可在通话中热替换（TURN 短期凭据 1h 到期后，新 PeerConnection
    // 与重连时使用新凭据；由 CallViewModel 定期 fetchIceServers 刷新）
    @Volatile
    private var configuredIceServers: List<CallIceServer> = resolveIceServers(initialIceServers)

    @Volatile
    internal var peerConnection: PeerConnection? = null
        private set

    private val directCallGate = CallSessionGate()
    private var directCallSession = 0L

    // BUG 1 fix: 缓冲在 remote description 设置前到达的 ICE candidate
    private val remoteDescriptionSet = AtomicBoolean(false)
    private val pendingIceCandidates = CopyOnWriteArrayList<IceCandidate>()

    private var onIceCandidate: ((IceCandidate) -> Unit)? = null
    private var onRemoteStream: ((MediaStream) -> Unit)? = null
    private var remoteMediaStream: MediaStream? = null

    // 远端视频轨道缓存：onTrack 到达时可能 remoteRenderer 还未 attach，
    // 先缓存 track，等 attachRemoteRenderer 时再补 addSink，解决视频黑屏竞态
    internal var remoteVideoTrack: VideoTrack? = null
        private set

    internal fun refreshIceServers(servers: List<CallIceServer>): PeerConnection.RTCConfiguration {
        configuredIceServers = resolveIceServers(servers)
        val freshConfig = buildRtcConfiguration()
        // 活跃直连/群 PeerConnection 立即换上新 TURN 凭据；之后触发 restartIce 时
        // 新候选会使用刷新后的配置，不再等到通话重建才生效。
        runCatching { peerConnection?.setConfiguration(freshConfig) }
        return freshConfig
    }

    internal fun currentIceServers(): List<CallIceServer> = configuredIceServers

    internal fun buildIceServers(): List<PeerConnection.IceServer> =
        buildWebRtcIceServers(resolveIceServers(configuredIceServers))

    internal fun buildRtcConfiguration(): PeerConnection.RTCConfiguration =
        PeerConnection.RTCConfiguration(buildIceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // 持续收集 ICE 候选：网络切换时自动尝试新路径，弱网重连的基础
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

    internal fun setOnRemoteStreamListener(listener: (MediaStream) -> Unit) {
        if (!isReleased()) onRemoteStream = listener
    }

    internal fun clearCallbacks() {
        onIceCandidate = null
        onRemoteStream = null
    }

    internal fun clearIceCandidateCallback() {
        onIceCandidate = null
    }

    internal fun hasActiveConnection(): Boolean = peerConnection != null

    /**
     * 发起通话
     *
     * @param type 通话类型
     * @param onIceCandidate ICE 候选回调（用于信令）
     * @param onOfferCreated Offer SDP 回调（用于信令）
     */
    internal fun startCall(
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onOfferCreated: (SessionDescription) -> Unit
    ) {
        ensureNotReleased()
        initialize()
        checkNoActiveCall()
        val session = directCallGate.begin().also { directCallSession = it }
        this.onIceCandidate = onIceCandidate
        callType.value = type
        try {
            mediaController.startAudio(type)
            if (!createPeerConnection(type, session)) throw WebRTCException("peer connection unavailable")
            callState.value = CallState.CALLING

            val constraints = buildOfferReceiveConstraints(type)

            peerConnection?.createOffer(object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    if (!isCurrentDirectCall(session)) return
                    val created = sdp ?: return reportDirectOperationError(session, "offer creation returned no SDP")
                    val connection = peerConnection
                        ?: return reportDirectOperationError(session, "peer connection released before local offer")
                    runCatching {
                        connection.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                if (isCurrentDirectCall(session)) invokeWebRtcCallbackSafely { onOfferCreated(created) }
                            }
                            override fun onCreateFailure(p0: String?) {}
                            override fun onSetFailure(error: String?) {
                                reportDirectOperationError(session, "set local offer failed: ${error.orEmpty()}")
                            }
                        }, created)
                    }.onFailure { error ->
                        reportDirectOperationError(session, "set local offer failed: ${error.message.orEmpty()}")
                    }
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(error: String?) { reportDirectOperationError(session, "create offer failed: ${error.orEmpty()}") }
                override fun onSetFailure(error: String?) {}
            }, constraints)
        } catch (error: Throwable) {
            cleanupCallResources()
            callState.value = CallState.IDLE
            throw error
        }
    }

    /**
     * 接听来电
     *
     * @param remoteOfferSdp 对方的 Offer SDP
     * @param onAnswerCreated Answer SDP 回调（用于信令）
     */
    internal fun answerCall(
        remoteOfferSdp: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onAnswerCreated: (SessionDescription) -> Unit
    ) {
        ensureNotReleased()
        initialize()
        checkNoActiveCall()
        val session = directCallGate.begin().also { directCallSession = it }
        this.onIceCandidate = onIceCandidate
        callType.value = type
        try {
            mediaController.startAudio(type)
            if (!createPeerConnection(type, session)) throw WebRTCException("peer connection unavailable")
            callState.value = CallState.RINGING

            val offer = SessionDescription(SessionDescription.Type.OFFER, remoteOfferSdp)
            peerConnection?.setRemoteDescription(object : SdpObserver {
                override fun onCreateSuccess(p0: SessionDescription?) {}
                override fun onSetSuccess() {
                    if (!isCurrentDirectCall(session)) return
                    // BUG 1 fix: remote description 已设置，flush 缓冲的 ICE candidate
                    remoteDescriptionSet.set(true)
                    val pending = ArrayList(pendingIceCandidates)
                    pendingIceCandidates.clear()
                    pending.forEach { runCatching { peerConnection?.addIceCandidate(it) } }
                    val constraints = buildOfferReceiveConstraints(type)

                    val connection = peerConnection
                        ?: return reportDirectOperationError(session, "peer connection released before answer")
                    runCatching { connection.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(sdp: SessionDescription?) {
                            if (!isCurrentDirectCall(session)) return
                            val created = sdp ?: return reportDirectOperationError(session, "answer creation returned no SDP")
                            val activeConnection = peerConnection
                                ?: return reportDirectOperationError(session, "peer connection released before local answer")
                            runCatching {
                                activeConnection.setLocalDescription(object : SdpObserver {
                                    override fun onCreateSuccess(p0: SessionDescription?) {}
                                    override fun onSetSuccess() {
                                        if (!isCurrentDirectCall(session)) return
                                        // BUG 3 fix: 不在此处设 CONNECTED，等 ICE onIceConnectionChange 回调设
                                        invokeWebRtcCallbackSafely { onAnswerCreated(created) }
                                    }
                                    override fun onCreateFailure(p0: String?) {}
                                    override fun onSetFailure(error: String?) {
                                        reportDirectOperationError(session, "set local answer failed: ${error.orEmpty()}")
                                    }
                                }, created)
                            }.onFailure { error ->
                                reportDirectOperationError(session, "set local answer failed: ${error.message.orEmpty()}")
                            }
                        }
                        override fun onSetSuccess() {}
                        override fun onCreateFailure(error: String?) { reportDirectOperationError(session, "create answer failed: ${error.orEmpty()}") }
                        override fun onSetFailure(error: String?) {}
                    }, constraints) }.onFailure { error ->
                        reportDirectOperationError(session, "create answer failed: ${error.message.orEmpty()}")
                    }
                }
                override fun onCreateFailure(p0: String?) {}
                override fun onSetFailure(error: String?) { reportDirectOperationError(session, "set remote offer failed: ${error.orEmpty()}") }
            }, offer)
        } catch (error: Throwable) {
            cleanupCallResources()
            callState.value = CallState.IDLE
            throw error
        }
    }

    /**
     * 处理对方的 Answer SDP
     */
    internal fun handleAnswer(sdp: String) {
        if (isReleased()) return
        val session = directCallSession
        if (!isCurrentDirectCall(session)) return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        val connection = peerConnection ?: return
        runCatching { connection.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onSetSuccess() {
                if (!isCurrentDirectCall(session)) return
                // BUG 1 fix: remote description 已设置，flush 缓冲的 ICE candidate
                // BUG 3 fix: 不在此处设 CONNECTED，等 ICE onIceConnectionChange 回调设
                remoteDescriptionSet.set(true)
                val pending = ArrayList(pendingIceCandidates)
                pendingIceCandidates.clear()
                pending.forEach { runCatching { peerConnection?.addIceCandidate(it) } }
            }
            override fun onCreateFailure(p0: String?) {}
            override fun onSetFailure(error: String?) { reportDirectOperationError(session, "set remote answer failed: ${error.orEmpty()}") }
        }, answer) }.onFailure { error ->
            reportDirectOperationError(session, "set remote answer failed: ${error.message.orEmpty()}")
        }
    }

    /**
     * 添加 ICE 候选
     */
    internal fun addIceCandidate(candidate: IceCandidate) {
        if (isReleased()) return
        // 7th-round scan: 丢弃上一通/已结束通话残留的 ICE candidate，避免误应用到新连接
        val session = directCallSession
        if (!isCurrentDirectCall(session)) return
        if (!remoteDescriptionSet.get()) {
            pendingIceCandidates.add(candidate)
            return
        }
        runCatching { peerConnection?.addIceCandidate(candidate) }
    }

    /** 1:1 ICE FAILED / 弱网：由 CallViewModel 按 iceReconnectAction 预算调用。 */
    internal fun restartIce() {
        if (isReleased()) return
        try {
            peerConnection?.restartIce()
        } catch (error: Exception) {
            // 这里原先静默吞掉。重启 ICE 失败意味着弱网恢复不会发生：
            // 属于「用户感知得到、日志里却查不到」的那一类，至少留一行。
            android.util.Log.w("WebRTCManager", "restartIce failed: ${error.message}")
        }
    }

    internal fun invalidateDirectSessionIfCurrent(): Boolean {
        val session = directCallSession
        if (session != 0L && !directCallGate.isCurrent(session)) {
            // 晚到的旧会话清理回调（异步错误路径），新通话已 begin()，
            // 直接返回：既不动新会话的门/标记，也不销毁其 PeerConnection/轨道
            return false
        }
        if (session != 0L) {
            directCallGate.invalidate(session)
            directCallSession = 0L
        }
        return true
    }

    internal fun takeDirectConnection(): PeerConnection? {
        val directConnection = peerConnection
        peerConnection = null
        return directConnection
    }

    internal fun clearRemoteStateAndDisposeStream() {
        // BUG 1 fix: 清理 ICE candidate 缓冲
        remoteDescriptionSet.set(false)
        pendingIceCandidates.clear()
        remoteVideoTrack = null
        val syntheticRemoteStream = remoteMediaStream
        remoteMediaStream = null
        runCatching { syntheticRemoteStream?.dispose() }
    }

    private fun createPeerConnection(type: CallType, session: Long): Boolean {
        val rtcConfig = buildRtcConfiguration()

        peerConnection = peerConnectionFactory()?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (isCurrentDirectCall(session)) candidate?.let { value ->
                    invokeWebRtcCallbackSafely { onIceCandidate?.invoke(value) }
                }
            }
            override fun onAddStream(stream: MediaStream?) {
                if (isCurrentDirectCall(session)) stream?.let { value ->
                    invokeWebRtcCallbackSafely { onRemoteStream?.invoke(value) }
                }
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (!isCurrentDirectCall(session)) return
                if (state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED) {
                    // ICE 恢复连接，取消宽限期定时器
                    callState.value = CallState.CONNECTED
                    invokeWebRtcCallbackSafely { onIceConnectionRecovered()?.invoke() }
                } else if (state == PeerConnection.IceConnectionState.DISCONNECTED) {
                    // 宽限期由 CallViewModel 统一管理；恢复时必须显式回调取消超时。
                    // 主动触发 ICE 重启以加速恢复（弱网/网络切换场景）
                    try { peerConnection?.restartIce() } catch (_: Exception) {}
                    invokeWebRtcCallbackSafely { onIceConnectionDisconnected()?.invoke() }
                } else if (state == PeerConnection.IceConnectionState.FAILED) {
                    // 不在 restart 预算用尽前把 manager 标 DISCONNECTED，否则 VM 若尚未
                    // 抢先 CONNECTED 会直接丢掉 FAILED 回调，通话在 RINGING/CALLING 就死。
                    invokeWebRtcCallbackSafely { onIceConnectionFailed()?.invoke() }
                }
            }
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onTrack(transceiver: RtpTransceiver?) {
                if (!isCurrentDirectCall(session)) return
                transceiver?.receiver?.track()?.let { track ->
                    if (track is VideoTrack) {
                        // 缓存远端视频轨道，解决 onTrack 先于 attachRemoteRenderer 的竞态
                        // attach/detachRemoteRenderer 都持 this 锁；onTrack 必须同一把锁，
                        // 避免信令线程与 UI 线程的可见性/复合读写竞态。
                        synchronized(lock) {
                            if (isReleased()) return@let
                            remoteVideoTrack = track
                            // 如果 renderer 已就绪，立即添加 sink；否则等 attachRemoteRenderer 时补上
                            remoteRenderer()?.let { runCatching { track.addSink(it) } }
                        }
                        val listener = onRemoteStream
                        if (listener != null) {
                            peerConnectionFactory()?.createLocalMediaStream("remoteStream")?.let { stream ->
                                stream.addTrack(track)
                                val previousStream = remoteMediaStream
                                remoteMediaStream = stream
                                runCatching { previousStream?.dispose() }
                                invokeWebRtcCallbackSafely { listener(stream) }
                            }
                        }
                    }
                }
            }
        })

        val connection = peerConnection ?: return false

        // BUG 4 fix: 创建音频轨道前检查 RECORD_AUDIO 权限
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw WebRTCException("microphone_permission_required")
        }

        val audioTrack = mediaController.createLocalAudioTrack("localAudio") ?: run {
            runCatching { connection.dispose() }
            peerConnection = null
            return false
        }
        val audioAdded = runCatching {
            connection.addTrack(audioTrack, listOf("ARDAMSa0")) ?: error("audio sender unavailable")
        }.isSuccess
        if (!audioAdded) return false

        // BUG 4 fix: 创建视频轨道前检查 CAMERA 权限
        if (type == CallType.VIDEO) {
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw WebRTCException("camera_permission_required")
            }
            if (!mediaController.addVideoTrack(peerConnection)) {
                return false
            }
        }
        return true
    }

    private fun isCurrentDirectCall(session: Long): Boolean =
        !isReleased() && session != 0L && directCallGate.isCurrent(session)

    private fun reportDirectOperationError(session: Long, detail: String) {
        if (!isCurrentDirectCall(session)) return
        mainExecutor.execute {
            synchronized(lock) {
                if (!isCurrentDirectCall(session)) return@synchronized
                cleanupCallResources()
                callState.value = CallState.DISCONNECTED
                reportOperationError(null, detail)
            }
        }
    }
}
