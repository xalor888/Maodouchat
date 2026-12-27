package com.maodouchat.ui.navigation

import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import com.maodouchat.R
import com.maodouchat.call.IncomingCallWatcher
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.CallUiState
import com.maodouchat.domain.calls.IncomingCallCoordinator
import com.maodouchat.navigation.Routes
import com.maodouchat.ui.screen.call.CallScreen
import com.maodouchat.ui.screen.call.CallViewModel
import com.maodouchat.ui.screen.call.rememberCallRatingSession
import kotlinx.coroutines.flow.StateFlow


@Composable
internal fun IncomingCallObserver(navController: NavHostController) {
    val context = LocalContext.current
    // 执行层已收进非 ui 的 IncomingCallWatcher（通话族结构收口）；
    // 这里只负责启动与「来电路由」导航接线，文件内不再出现 MaodouchatApp 符号。
    val watcher = remember(context, navController) {
        IncomingCallWatcher(context.applicationContext) {
            navController.navigate(Routes.incomingCall()) {
                launchSingleTop = true
            }
        }
    }
    LaunchedEffect(watcher) {
        watcher.start(this)
    }
}

/**
 * 来电路由只依赖这一组呼叫动作，便于用 Compose 测试覆盖「接听成功后不得退出」。
 * 生产实现见 [CallViewModelIncomingRouteController]；媒体渲染回调默认 no-op。
 */
internal interface IncomingCallRouteController {
    val uiState: StateFlow<CallUiState>

    fun prepareIncomingCall(
        contactId: String,
        contactName: String,
        contactAvatar: String?,
        callType: CallType,
        offerSdp: String,
        callId: String,
        groupId: String,
        groupMemberIds: List<String>,
    )

    fun answerCall(contactId: String, contactName: String, callType: CallType, offerSdp: String)

    fun rejectIncomingCall()

    fun hangUp()

    fun clearError() {}
    fun toggleMute(muted: Boolean) {}
    fun toggleVideo(enabled: Boolean) {}
    fun switchCamera() {}
    fun selectAudioRoute(route: CallAudioRoute) {}
    fun attachLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer) {}
    fun attachRemoteRenderer(renderer: org.webrtc.SurfaceViewRenderer) {}
    fun attachGroupRemoteRenderer(userId: String, renderer: org.webrtc.SurfaceViewRenderer) {}
    fun detachLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer) {}
    fun detachRemoteRenderer(renderer: org.webrtc.SurfaceViewRenderer) {}
    fun detachGroupRemoteRenderer(userId: String, renderer: org.webrtc.SurfaceViewRenderer) {}
    fun currentCallId(): String = ""
}

private class CallViewModelIncomingRouteController(
    private val viewModel: CallViewModel,
) : IncomingCallRouteController {
    override val uiState: StateFlow<CallUiState> get() = viewModel.uiState

    override fun prepareIncomingCall(
        contactId: String,
        contactName: String,
        contactAvatar: String?,
        callType: CallType,
        offerSdp: String,
        callId: String,
        groupId: String,
        groupMemberIds: List<String>,
    ) = viewModel.prepareIncomingCall(
        contactId = contactId,
        contactName = contactName,
        contactAvatar = contactAvatar,
        callType = callType,
        offerSdp = offerSdp,
        callId = callId,
        groupId = groupId,
        groupMemberIds = groupMemberIds,
    )

    override fun answerCall(contactId: String, contactName: String, callType: CallType, offerSdp: String) =
        viewModel.answerCall(
            contactId = contactId,
            contactName = contactName,
            callType = callType,
            offerSdp = offerSdp,
        )

    override fun rejectIncomingCall() = viewModel.rejectIncomingCall()
    override fun hangUp() = viewModel.hangUp()
    override fun clearError() = viewModel.clearError()
    override fun toggleMute(muted: Boolean) = viewModel.toggleMute(muted)
    override fun toggleVideo(enabled: Boolean) = viewModel.toggleVideo(enabled)
    override fun switchCamera() = viewModel.switchCamera()
    override fun selectAudioRoute(route: CallAudioRoute) = viewModel.selectAudioRoute(route)
    override fun attachLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer) = viewModel.attachLocalRenderer(renderer)
    override fun attachRemoteRenderer(renderer: org.webrtc.SurfaceViewRenderer) = viewModel.attachRemoteRenderer(renderer)
    override fun attachGroupRemoteRenderer(userId: String, renderer: org.webrtc.SurfaceViewRenderer) =
        viewModel.attachGroupRemoteRenderer(userId, renderer)

    override fun detachLocalRenderer(renderer: org.webrtc.SurfaceViewRenderer) = viewModel.detachLocalRenderer(renderer)
    override fun detachRemoteRenderer(renderer: org.webrtc.SurfaceViewRenderer) = viewModel.detachRemoteRenderer(renderer)
    override fun detachGroupRemoteRenderer(userId: String, renderer: org.webrtc.SurfaceViewRenderer) =
        viewModel.detachGroupRemoteRenderer(userId, renderer)
    override fun currentCallId(): String = viewModel.currentCallId()
}

@Composable
private fun rememberIncomingRouteController(): IncomingCallRouteController {
    val callViewModel: CallViewModel = viewModel()
    return remember(callViewModel) { CallViewModelIncomingRouteController(callViewModel) }
}

@Composable
internal fun IncomingCallRoute(
    navController: NavHostController,
    entryId: String,
    controller: IncomingCallRouteController = rememberIncomingRouteController(),
) {
    val context = LocalContext.current
    val voiceCallPermissionMsg = stringResource(R.string.chat_permission_voice_call)
    val videoCallPermissionMsg = stringResource(R.string.chat_permission_video_call)
    val callState by controller.uiState.collectAsStateWithLifecycle()
    // pending 变成 null 只代表「已消费」，不代表来电页要退出。
    // 进入该 back stack entry 时固定一份快照，配合 callState 判断页面是否仍有通话要展示；
    // 否则接听后 consumePending() 触发的重组会把刚接通的来电页 pop 掉并挂断。
    val pending by IncomingCallCoordinator.pending.collectAsStateWithLifecycle()
    val routeSnapshot = remember(entryId) { pending }
    val incomingCall = pending ?: routeSnapshot
    // 用 rememberSaveable 保存"待接听"标记，旋转屏幕后仍能触发接听
    var pendingAccept by rememberSaveable { mutableStateOf(false) }

    // 当 pendingAccept 变为 true 时执行实际接听
    // 接听成功后再消费 pending，避免进入来电页的首次组合就清空来电信息。
    LaunchedEffect(pendingAccept) {
        if (!pendingAccept) return@LaunchedEffect
        // 重新读取 pending（非消费读）用于 answer 参数
        val pendingRef = IncomingCallCoordinator.peekPending()
        if (pendingRef != null) {
            controller.answerCall(
                contactId = pendingRef.contactId,
                contactName = pendingRef.contactName,
                callType = pendingRef.callType,
                offerSdp = pendingRef.offerSdp,
            )
            IncomingCallCoordinator.consumePending()
        }
        // 允许接听失败后再次点击：若一直保持 true，后续点击不会再触发本 effect。
        pendingAccept = false
    }

    // 通话权限统一走 CallPermissionGate：策略（CallType→运行时权限）只此一处，
    // 各入口只管 launcher 注册与授权后的动作。
    val gateCallType = incomingCall?.callType ?: callState.callType
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = com.maodouchat.call.CallPermissionGate.requiredPermissions(gateCallType).all {
            grants[it] == true ||
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) pendingAccept = true
        else Toast.makeText(
            context,
            if (gateCallType == CallType.VIDEO) videoCallPermissionMsg else voiceCallPermissionMsg,
            Toast.LENGTH_SHORT
        ).show()
    }

    // 没有 live pending、没有待接听标记，且 ViewModel 也不在通话中，才是真正的空路由。
    // 接听后 pending 已消费但 callState 仍为 RINGING/CONNECTED，不得 pop。
    if (pending == null && !pendingAccept && callState.callState == CallState.IDLE) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }

    val exitEndedCall: () -> Unit = {
        val currentPending = IncomingCallCoordinator.peekPending()
        val endedCallId = incomingCall?.callId.orEmpty()
        val endedContactId = incomingCall?.contactId.orEmpty()
        val sameEndedCall = currentPending == null ||
            (endedCallId.isNotBlank() && currentPending.callId == endedCallId) ||
            (endedCallId.isBlank() && currentPending.contactId == endedContactId)
        if (sameEndedCall) {
            IncomingCallCoordinator.clear()
            navController.popBackStack()
        }
    }

    val resolvedCallType = incomingCall?.callType ?: callState.callType
    val resolvedContactId = incomingCall?.contactId ?: callState.contactId
    val resolvedContactName = incomingCall?.contactName ?: callState.contactName
    val ratingSession = rememberCallRatingSession(
        callState = callState.callState,
        duration = callState.duration,
        errorMessage = callState.errorMessage,
        isVideo = resolvedCallType == CallType.VIDEO,
        liveCallId = controller.currentCallId().ifBlank { incomingCall?.callId.orEmpty() },
        peerId = resolvedContactId,
        peerName = resolvedContactName,
        onExit = exitEndedCall,
    )

    BackHandler {
        when (callState.callState) {
            // 通话中按返回不销毁通话：挂断走页面按钮，桌面键走画中画。
            CallState.CALLING, CallState.CONNECTED -> Unit
            CallState.DISCONNECTED -> ratingSession.onSkip()
            else -> {
                if (callState.isIncoming) controller.rejectIncomingCall()
                IncomingCallCoordinator.clear()
                navController.popBackStack()
            }
        }
    }

    LaunchedEffect(pending) {
        val fresh = pending ?: return@LaunchedEffect
        controller.prepareIncomingCall(
            contactId = fresh.contactId,
            contactName = fresh.contactName,
            contactAvatar = null,
            callType = fresh.callType,
            offerSdp = fresh.offerSdp,
            callId = fresh.callId,
            groupId = fresh.groupId,
            groupMemberIds = fresh.groupMemberIds
        )
        // 系统 Telecom「接听」已确认 → 进入即自动接听（权限已由系统通话流程授予，
        // 仍走统一权限请求以防 RECORD_AUDIO 缺失）。autoAnswer 随 PendingIncomingCall 绑定，无串单风险。
        if (fresh.autoAnswer) {
            com.maodouchat.call.CallPermissionGate.ensurePermissions(
                context, gateCallType, callPermissionLauncher::launch
            ) { pendingAccept = true }
        }
    }

    CallScreen(
        contactName = resolvedContactName,
        callType = resolvedCallType,
        isIncoming = callState.isIncoming,
        isGroupCall = callState.isGroupCall,
        callState = callState.callState,
        duration = ratingSession.displayDuration,
        isInitializing = callState.isInitializing,
        networkReconnecting = callState.networkReconnecting,
        networkQuality = callState.networkStats,
        iceStunOnly = callState.iceStunOnly,
        availableAudioRoutes = callState.availableAudioRoutes,
        selectedAudioRoute = callState.selectedAudioRoute,
        groupParticipants = callState.groupParticipants,
        errorMessage = callState.errorMessage,
        nativeDownloadProgress = callState.nativeDownloadProgress,
        onDismissError = { controller.clearError() },
        onAccept = {
            // 先标记"待接听"，权限通过后再触发 LaunchedEffect 执行 answerCall
            com.maodouchat.call.CallPermissionGate.ensurePermissions(
                context, gateCallType, callPermissionLauncher::launch
            ) { pendingAccept = true }
        },
        onHangUp = {
            if (callState.callState == CallState.DISCONNECTED) {
                ratingSession.onSkip()
            } else if (ratingSession.shouldStayOnHangUp()) {
                controller.hangUp()
            } else {
                if (callState.callState == CallState.RINGING && callState.isIncoming) {
                    controller.rejectIncomingCall()
                } else {
                    controller.hangUp()
                }
                exitEndedCall()
            }
        },
        onToggleMute = { controller.toggleMute(it) },
        onToggleVideo = { controller.toggleVideo(it) },
        onSwitchCamera = { controller.switchCamera() },
        onSelectAudioRoute = { controller.selectAudioRoute(it) },
        onLocalRendererReady = { controller.attachLocalRenderer(it) },
        onRemoteRendererReady = { controller.attachRemoteRenderer(it) },
        onLocalRendererReleased = { controller.detachLocalRenderer(it) },
        onRemoteRendererReleased = { controller.detachRemoteRenderer(it) },
        onGroupRemoteRendererReady = { userId, renderer -> controller.attachGroupRemoteRenderer(userId, renderer) },
        onGroupRemoteRendererReleased = { userId, renderer -> controller.detachGroupRemoteRenderer(userId, renderer) },
        showCallRating = ratingSession.showRating,
        callRatingSubmitted = ratingSession.submitted,
        onCallRatingInteract = ratingSession.onInteract,
        onSubmitCallRating = ratingSession.onSubmit,
        onSkipCallRating = ratingSession.onSkip,
    )
}
