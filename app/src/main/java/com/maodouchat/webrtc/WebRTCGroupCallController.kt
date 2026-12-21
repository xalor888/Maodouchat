package com.maodouchat.webrtc

import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.GroupPeerConnectionState
import com.maodouchat.domain.calls.WebRTCException
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 群通话 Mesh 控制器：负责每对端 PeerConnection 管理、Offer/Answer/ICE 协商与缓冲、
 * 远端视频轨道绑定与释放、以及群对端会话门禁与错误上报。
 *
 * 从 `WebRTCManager` 拆分而来；锁与 [WebRTCManager] 共用同一个监视器（`lock`）。
 */
internal class WebRTCGroupCallController(
    private val mainExecutor: Executor,
    private val lock: Any,
    private val mediaController: WebRTCMediaController,
    private val peerController: WebRTCPeerController,
    private val peerConnectionFactory: () -> PeerConnectionFactory?,
    private val isReleased: () -> Boolean,
    private val ensureNotReleased: () -> Unit,
    private val initialize: () -> Unit,
    private val cleanupUnusedGroupMedia: () -> Unit,
    private val reportOperationError: (String?, String) -> Unit,
    private val onGroupPeerStateChanged: () -> ((String, GroupPeerConnectionState) -> Unit)?,
    private val onGroupPeerVideoChanged: () -> ((String, Boolean) -> Unit)?,
) {
    // 群通话：每对端一个 PeerConnection，key 为对端 userId
    private val peerConnections: MutableMap<String, PeerConnection> = ConcurrentHashMap()
    private val peerTypes: MutableMap<String, CallType> = ConcurrentHashMap()
    private val groupPeerSessions = ConcurrentHashMap<String, Long>()
    private val groupPeerSessionCounter = AtomicLong(0L)
    internal val groupRemoteVideoTracks: MutableMap<String, VideoTrack> = ConcurrentHashMap()
    internal val groupRemoteRenderers: MutableMap<String, SurfaceViewRenderer> = ConcurrentHashMap()
    private val groupRemoteDescriptionSet = ConcurrentHashMap<String, AtomicBoolean>()
    private val groupPendingIceCandidates = ConcurrentHashMap<String, CopyOnWriteArrayList<IceCandidate>>()

    internal fun applyIceConfiguration(freshConfig: PeerConnection.RTCConfiguration) {
        peerConnections.values.forEach { connection ->
            runCatching { connection.setConfiguration(freshConfig) }
        }
    }

    internal fun connections(): Collection<PeerConnection> = peerConnections.values

    internal fun isEmpty(): Boolean = peerConnections.isEmpty()

    internal fun hasGroupPeer(peerUserId: String): Boolean = peerConnections.containsKey(peerUserId)

    internal fun groupPeerCount(): Int = peerConnections.size

    internal fun clearSessions() {
        groupPeerSessions.clear()
    }

    internal fun takeConnectionsAndClear(): List<PeerConnection> {
        val groupConnections = peerConnections.values.toList()
        peerConnections.clear()
        peerTypes.clear()
        groupRemoteVideoTracks.clear()
        groupRemoteDescriptionSet.clear()
        groupPendingIceCandidates.clear()
        return groupConnections
    }

    /**
     * 群通话：给指定对端创建一个 PeerConnection
     */
    internal fun startGroupCallToPeer(
        peerUserId: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onOfferCreated: (SessionDescription) -> Unit
    ) {
        ensureNotReleased()
        initialize()
        check(!peerController.hasActiveConnection()) { "direct call already active" }
        val mediaReady = try {
            mediaController.ensureLocalMedia(type)
        } catch (error: Throwable) {
            cleanupUnusedGroupMedia()
            throw error
        }
        if (!mediaReady) {
            cleanupUnusedGroupMedia()
            return reportOperationError(peerUserId, "local media unavailable")
        }
        val pc = try {
            createPeerConnectionFor(peerUserId, type, onIceCandidate)
        } catch (error: Throwable) {
            cleanupUnusedGroupMedia()
            throw error
        } ?: run {
            cleanupUnusedGroupMedia()
            return reportOperationError(peerUserId, "peer connection unavailable")
        }
        val session = groupPeerSessions[peerUserId]
            ?: throw WebRTCException("group peer session unavailable")
        peerConnections.put(peerUserId, pc)?.let { previous -> runCatching { previous.dispose() } }
        peerTypes[peerUserId] = type
        invokeWebRtcCallbackSafely { onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.CONNECTING) }
        val constraints = buildOfferReceiveConstraints(type)
        try {
            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    if (!isCurrentGroupPeer(peerUserId, session)) return
                    val created = sdp ?: return reportGroupOperationError(peerUserId, session, "offer creation returned no SDP")
                    runCatching {
                        pc.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(p0: SessionDescription?) {}
                            override fun onSetSuccess() {
                                if (isCurrentGroupPeer(peerUserId, session)) invokeWebRtcCallbackSafely { onOfferCreated(created) }
                            }
                            override fun onCreateFailure(p0: String?) {}
                            override fun onSetFailure(error: String?) {
                                if (isCurrentGroupPeer(peerUserId, session)) {
                                    reportGroupOperationError(peerUserId, session, "set local offer failed: ${error.orEmpty()}")
                                }
                            }
                        }, created)
                    }.onFailure { error ->
                        reportGroupOperationError(peerUserId, session, "set local offer failed: ${error.message.orEmpty()}")
                    }
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(error: String?) {
                    if (isCurrentGroupPeer(peerUserId, session)) {
                        reportGroupOperationError(peerUserId, session, "create offer failed: ${error.orEmpty()}")
                    }
                }
                override fun onSetFailure(error: String?) {}
            }, constraints)
        } catch (error: Throwable) {
            removeGroupPeer(peerUserId)
            cleanupUnusedGroupMedia()
            throw error
        }
    }

    /** 群通话：处理收到的 Answer */
    internal fun handleGroupAnswer(peerUserId: String, sdp: String) {
        val session = groupPeerSessions[peerUserId] ?: return
        val pc = peerConnections[peerUserId] ?: return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        runCatching { pc.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onSetSuccess() {
                // 回调在途时 pc 可能已被 removeGroupPeer 替换/销毁，与
                // acceptGroupOffer 的 onSetSuccess 一致做 session 门禁，且不把 stale
                // 的 remoteDescriptionSet 留给该 peer 的下一个 session（否则新 session
                // 的候选会在远端描述未设置时被直接 add 丢弃）
                if (!isCurrentGroupPeer(peerUserId, session)) return@onSetSuccess
                // BUG 1 fix: remote description 已设置，flush 缓冲的 ICE candidate
                val set = groupRemoteDescriptionSet.computeIfAbsent(peerUserId) { AtomicBoolean(false) }
                set.set(true)
                val pending = ArrayList(groupPendingIceCandidates[peerUserId].orEmpty())
                groupPendingIceCandidates[peerUserId]?.clear()
                pending.forEach { runCatching { pc.addIceCandidate(it) } }
            }
            override fun onCreateFailure(p0: String?) {}
            override fun onSetFailure(error: String?) {
                if (!isCurrentGroupPeer(peerUserId, session)) return@onSetFailure
                reportGroupOperationError(peerUserId, session, "set remote answer failed: ${error.orEmpty()}")
            }
        }, answer) }.onFailure { error ->
            reportGroupOperationError(peerUserId, session, "set remote answer failed: ${error.message.orEmpty()}")
        }
    }

    /** 群通话：处理收到的 Offer 并应答（主动加入方） */
    internal fun acceptGroupOffer(
        peerUserId: String,
        remoteOfferSdp: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit,
        onAnswerCreated: (SessionDescription) -> Unit
    ) {
        ensureNotReleased()
        initialize()
        check(!peerController.hasActiveConnection()) { "direct call already active" }
        val mediaReady = try {
            mediaController.ensureLocalMedia(type)
        } catch (error: Throwable) {
            cleanupUnusedGroupMedia()
            throw error
        }
        if (!mediaReady) {
            cleanupUnusedGroupMedia()
            return reportOperationError(peerUserId, "local media unavailable")
        }
        val pc = try {
            createPeerConnectionFor(peerUserId, type, onIceCandidate)
        } catch (error: Throwable) {
            cleanupUnusedGroupMedia()
            throw error
        } ?: run {
            cleanupUnusedGroupMedia()
            return reportOperationError(peerUserId, "peer connection unavailable")
        }
        val session = groupPeerSessions[peerUserId]
            ?: throw WebRTCException("group peer session unavailable")
        peerConnections.put(peerUserId, pc)?.let { previous -> runCatching { previous.dispose() } }
        peerTypes[peerUserId] = type
        invokeWebRtcCallbackSafely { onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.CONNECTING) }
        val offer = SessionDescription(SessionDescription.Type.OFFER, remoteOfferSdp)
        try {
            pc.setRemoteDescription(object : SdpObserver {
                override fun onCreateSuccess(p0: SessionDescription?) {}
                override fun onSetSuccess() {
                    if (!isCurrentGroupPeer(peerUserId, session)) return
                    // BUG 1 fix: remote description 已设置，flush 缓冲的 ICE candidate
                    val set = groupRemoteDescriptionSet.computeIfAbsent(peerUserId) { AtomicBoolean(false) }
                    set.set(true)
                    val pending = ArrayList(groupPendingIceCandidates[peerUserId].orEmpty())
                    groupPendingIceCandidates[peerUserId]?.clear()
                    pending.forEach { runCatching { pc.addIceCandidate(it) } }
                    val constraints = buildOfferReceiveConstraints(type)
                    runCatching { pc.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(sdp: SessionDescription?) {
                            if (!isCurrentGroupPeer(peerUserId, session)) return
                            val created = sdp ?: return reportGroupOperationError(peerUserId, session, "answer creation returned no SDP")
                            runCatching {
                                pc.setLocalDescription(object : SdpObserver {
                                    override fun onCreateSuccess(p0: SessionDescription?) {}
                                    override fun onSetSuccess() {
                                        if (isCurrentGroupPeer(peerUserId, session)) invokeWebRtcCallbackSafely { onAnswerCreated(created) }
                                    }
                                    override fun onCreateFailure(p0: String?) {}
                                    override fun onSetFailure(error: String?) {
                                        if (isCurrentGroupPeer(peerUserId, session)) {
                                            reportGroupOperationError(peerUserId, session, "set local answer failed: ${error.orEmpty()}")
                                        }
                                    }
                                }, created)
                            }.onFailure { error ->
                                reportGroupOperationError(peerUserId, session, "set local answer failed: ${error.message.orEmpty()}")
                            }
                        }
                        override fun onSetSuccess() {}
                        override fun onCreateFailure(error: String?) {
                            if (isCurrentGroupPeer(peerUserId, session)) {
                                reportGroupOperationError(peerUserId, session, "create answer failed: ${error.orEmpty()}")
                            }
                        }
                        override fun onSetFailure(p0: String?) {}
                    }, constraints) }.onFailure { error ->
                        reportGroupOperationError(peerUserId, session, "create answer failed: ${error.message.orEmpty()}")
                    }
                }
                override fun onCreateFailure(p0: String?) {}
                override fun onSetFailure(error: String?) {
                    if (isCurrentGroupPeer(peerUserId, session)) {
                        reportGroupOperationError(peerUserId, session, "set remote offer failed: ${error.orEmpty()}")
                    }
                }
            }, offer)
        } catch (error: Throwable) {
            removeGroupPeer(peerUserId)
            cleanupUnusedGroupMedia()
            throw error
        }
    }

    /**
     * 群通话：把 ICE 候选发给对应对端
     */
    internal fun addGroupIceCandidate(peerUserId: String, candidate: IceCandidate) {
        // 7th-round scan: 仅当该对端仍属于当前群通话 session 才处理，丢弃残留/已退出 peer 的候选
        val session = groupPeerSessions[peerUserId] ?: return
        if (!isCurrentGroupPeer(peerUserId, session)) return
        val set = groupRemoteDescriptionSet.computeIfAbsent(peerUserId) { AtomicBoolean(false) }
        if (!set.get()) {
            groupPendingIceCandidates.computeIfAbsent(peerUserId) { CopyOnWriteArrayList() }.add(candidate)
            return
        }
        runCatching { peerConnections[peerUserId]?.addIceCandidate(candidate) }
    }

    /** 群通话：关闭与某对端的连接 */
    internal fun removeGroupPeer(peerUserId: String) {
        groupPeerSessions.remove(peerUserId)
        peerConnections.remove(peerUserId)?.let { runCatching { it.dispose() } }
        peerTypes.remove(peerUserId)
        // BUG 1 fix: 清理该对端的 ICE candidate 缓冲
        groupRemoteDescriptionSet.remove(peerUserId)
        groupPendingIceCandidates.remove(peerUserId)
        groupRemoteVideoTracks.remove(peerUserId)?.let { track ->
            groupRemoteRenderers[peerUserId]?.let { renderer -> runCatching { track.removeSink(renderer) } }
        }
        groupRemoteRenderers.remove(peerUserId)?.let { renderer -> runCatching { renderer.release() } }
        invokeWebRtcCallbackSafely { onGroupPeerVideoChanged()?.invoke(peerUserId, false) }
    }

    private fun createPeerConnectionFor(
        peerUserId: String,
        type: CallType,
        onIceCandidate: (IceCandidate) -> Unit
    ): PeerConnection? {
        val factory = peerConnectionFactory() ?: return null
        val session = groupPeerSessionCounter.incrementAndGet()
        val rtcConfig = peerController.buildRtcConfiguration()
        val observer = object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                if (!isCurrentGroupPeer(peerUserId, session)) return
                when (newState) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> invokeWebRtcCallbackSafely {
                        onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.CONNECTED)
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        // 群 mesh 弱网：主动 ICE 重启加速恢复
                        try { peerConnections[peerUserId]?.restartIce() } catch (_: Exception) {}
                        invokeWebRtcCallbackSafely { onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.RECONNECTING) }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        // FAILED 也尝试一次 ICE 重启
                        try { peerConnections[peerUserId]?.restartIce() } catch (_: Exception) {}
                        invokeWebRtcCallbackSafely { onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.FAILED) }
                    }
                    PeerConnection.IceConnectionState.CLOSED -> invokeWebRtcCallbackSafely {
                        onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.DISCONNECTED)
                    }
                    else -> Unit
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (isCurrentGroupPeer(peerUserId, session)) candidate?.let { value ->
                    invokeWebRtcCallbackSafely { onIceCandidate(value) }
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                if (isCurrentGroupPeer(peerUserId, session)) {
                    receiver?.track()?.let { track -> handleGroupRemoteTrack(peerUserId, track) }
                }
            }
            override fun onTrack(transceiver: RtpTransceiver?) {
                if (isCurrentGroupPeer(peerUserId, session)) {
                    transceiver?.receiver?.track()?.let { track -> handleGroupRemoteTrack(peerUserId, track) }
                }
            }
        }
        val connection = factory.createPeerConnection(rtcConfig, observer) ?: run {
            return null
        }
        val tracksAdded = runCatching {
            mediaController.currentAudioTrack()?.let { connection.addTrack(it, listOf()) ?: error("audio track unavailable") }
            if (type == CallType.VIDEO) {
                mediaController.localVideoTrack?.let { connection.addTrack(it, listOf()) ?: error("video track unavailable") }
            }
        }.isSuccess
        if (!tracksAdded) {
            runCatching { connection.dispose() }
            return null
        }
        groupPeerSessions[peerUserId] = session
        // 新 session 重置该 peer 的远端描述/候选缓冲标志，上一 session 的 stale
        // 状态不能留给新连接（否则新 session 候选会在远端描述未设置时被直接 add 丢弃）
        groupRemoteDescriptionSet[peerUserId]?.set(false)
        groupPendingIceCandidates[peerUserId]?.clear()
        return connection
    }

    private fun handleGroupRemoteTrack(peerUserId: String, track: MediaStreamTrack) {
        if (track !is VideoTrack) return
        synchronized(lock) {
            val previous = groupRemoteVideoTracks.put(peerUserId, track)
            if (previous !== track) {
                groupRemoteRenderers[peerUserId]?.let { renderer ->
                    previous?.let { old -> runCatching { old.removeSink(renderer) } }
                    runCatching { track.addSink(renderer) }
                }
            }
        }
        invokeWebRtcCallbackSafely { onGroupPeerVideoChanged()?.invoke(peerUserId, true) }
    }

    private fun isCurrentGroupPeer(peerUserId: String, session: Long): Boolean =
        !isReleased() && groupPeerSessions[peerUserId] == session

    private fun reportGroupOperationError(peerUserId: String, session: Long, detail: String) {
        if (!isCurrentGroupPeer(peerUserId, session)) return
        mainExecutor.execute {
            synchronized(lock) {
                if (!isCurrentGroupPeer(peerUserId, session)) return@synchronized
                invokeWebRtcCallbackSafely { onGroupPeerStateChanged()?.invoke(peerUserId, GroupPeerConnectionState.FAILED) }
                removeGroupPeer(peerUserId)
                cleanupUnusedGroupMedia()
                reportOperationError(peerUserId, detail)
            }
        }
    }
}
