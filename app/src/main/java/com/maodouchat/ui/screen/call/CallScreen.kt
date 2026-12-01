package com.maodouchat.ui.screen.call

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SignalCellularConnectedNoInternet0Bar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.GroupCallParticipantUi
import com.maodouchat.domain.calls.GroupCallPolicy
import com.maodouchat.domain.calls.NetworkQuality
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.rememberMotionPulse

/**
 * 音视频通话全屏页。
 *
 * 四态：来电响铃（接听/挂断）· 去电呼叫 · 通话中（静音/画中画/音频路由/摄像头/挂断）· 已结束。
 * 背景是深色渐变而不是纯黑：纯黑在视频被裁切/网络抖动时与控件融为一体，看不出边界；
 * 渐变让「玻璃控件」有可依附的层次。
 *
 * 结构拆分：联系人区 → `CallContactHeader`，底部控制 → `CallControls`（都在同包 `CallScreenControls.kt`）。
 * 本文件只负责场景层（远端视频 / 群网格 / 本地画中画）与顶部状态条。
 */
@Composable
fun CallScreen(
    contactName: String,
    contactAvatar: String? = null,
    callType: CallType = CallType.AUDIO,
    isIncoming: Boolean = false,
    isGroupCall: Boolean = false,
    callState: CallState = CallState.CALLING,
    duration: String = "00:00",
    isInitializing: Boolean = false,
    networkReconnecting: Boolean = false,
    networkQuality: NetworkQuality = NetworkQuality.UNKNOWN,
    iceStunOnly: Boolean = false,
    availableAudioRoutes: Set<CallAudioRoute> = emptySet(),
    selectedAudioRoute: CallAudioRoute? = null,
    groupParticipants: List<GroupCallParticipantUi> = emptyList(),
    errorMessage: String? = null,
    nativeDownloadProgress: Int = 0,
    onDismissError: () -> Unit = {},
    onHangUp: () -> Unit = {},
    onAccept: () -> Unit = {},
    onToggleMute: (Boolean) -> Unit = {},
    onToggleVideo: (Boolean) -> Unit = {},
    onSwitchCamera: () -> Unit = {},
    onSelectAudioRoute: (CallAudioRoute) -> Unit = {},
    onLocalRendererReady: ((org.webrtc.SurfaceViewRenderer) -> Unit)? = null,
    onRemoteRendererReady: ((org.webrtc.SurfaceViewRenderer) -> Unit)? = null,
    onGroupRemoteRendererReady: ((String, org.webrtc.SurfaceViewRenderer) -> Unit)? = null,
    onGroupRemoteRendererReleased: ((String, org.webrtc.SurfaceViewRenderer) -> Unit)? = null,
    onLocalRendererReleased: ((org.webrtc.SurfaceViewRenderer) -> Unit)? = null,
    onRemoteRendererReleased: ((org.webrtc.SurfaceViewRenderer) -> Unit)? = null
) {
    val context = LocalContext.current
    // rememberSaveable 保证旋转屏幕后静音/关摄像头状态不丢失（与实际 track 状态保持一致）
    var isMuted by rememberSaveable { mutableStateOf(false) }
    var isVideoOff by rememberSaveable { mutableStateOf(false) }
    var showAudioRoutes by rememberSaveable { mutableStateOf(false) }

    // 只在呼叫建立前运行；系统关闭动画后保持静态。
    val pulseScale by rememberMotionPulse(
        initialValue = 1f,
        targetValue = 1.15f,
        durationMillis = 1_200,
        label = "callingPulse",
        active = callState == CallState.CALLING,
        staticValue = 1f
    )

    // 注意：不再对 errorMessage 做 auto-hang-up —— ViewModel.startRingingTimeout
    // 已经调用 endCall(notifyPeer=true) 处理超时；重复调用会导致双 hang-up 信号

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1C2230), Color(0xFF101216), Color(0xFF07080A))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // 远端视频（全屏背景）
        if (!isGroupCall && callType == CallType.VIDEO && callState == CallState.CONNECTED && onRemoteRendererReady != null) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    org.webrtc.SurfaceViewRenderer(ctx).also { renderer ->
                        onRemoteRendererReady(renderer)
                    }
                },
                onRelease = { onRemoteRendererReleased?.invoke(it) },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isGroupCall && groupParticipants.isNotEmpty()) {
            GroupParticipantGrid(
                participants = groupParticipants,
                videoCall = callType == CallType.VIDEO,
                onRendererReady = onGroupRemoteRendererReady,
                onRendererReleased = onGroupRemoteRendererReleased,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 96.dp, bottom = 232.dp, start = MaodouDesign.Spacing.md, end = MaodouDesign.Spacing.md)
            )
        }

        // 本地视频（画中画小窗）
        if (callType == CallType.VIDEO && callState == CallState.CONNECTED && onLocalRendererReady != null) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    org.webrtc.SurfaceViewRenderer(ctx).also { renderer ->
                        onLocalRendererReady(renderer)
                    }
                },
                onRelease = { onLocalRendererReleased?.invoke(it) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    // 9.247：此前硬编码 48dp 不含状态栏，打孔屏上小窗顶进挖孔区
                    .statusBarsPadding()
                    .padding(top = MaodouDesign.Spacing.md, end = MaodouDesign.Spacing.lg)
                    .size(120.dp, 180.dp)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            )
        }

        CallStatusBanner(
            callState = callState,
            networkQuality = networkQuality,
            networkReconnecting = networkReconnecting,
            iceStunOnly = iceStunOnly,
            isGroupCall = isGroupCall,
            participantCount = groupParticipants.size,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // 主内容列：联系人区在上、控制区在下。insets 由内层各自消费，
        // 这里不再用固定的 96dp/72dp 顶部/底部内边距（小屏会裁掉挂断键）。
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = MaodouDesign.Size.topBarHeight)
        ) {
            CallContactHeader(
                contactName = contactName,
                contactAvatar = contactAvatar,
                callType = callType,
                callState = callState,
                isIncoming = isIncoming,
                isGroupCall = isGroupCall,
                duration = duration,
                isInitializing = isInitializing,
                nativeDownloadProgress = nativeDownloadProgress,
                errorMessage = errorMessage,
                pulseScale = pulseScale,
                onDismissError = onDismissError
            )
            CallControls(
                callState = callState,
                isIncoming = isIncoming,
                callType = callType,
                isMuted = isMuted,
                isVideoOff = isVideoOff,
                availableAudioRoutes = availableAudioRoutes,
                selectedAudioRoute = selectedAudioRoute,
                onToggleMute = { isMuted = it; onToggleMute(it) },
                onToggleVideo = { isVideoOff = !it; onToggleVideo(it) },
                onSwitchCamera = onSwitchCamera,
                onOpenAudioRoutes = { showAudioRoutes = true },
                onMinimize = {
                    val activity = context as? android.app.Activity
                    if (activity != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                        activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
                    ) {
                        runCatching {
                            val builder = android.app.PictureInPictureParams.Builder()
                                .setAspectRatio(android.util.Rational(16, 9))
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                                // 同 MainActivity：lint 建议 autoEnter + sourceRectHint（本按钮为显式入口）
                                val rect = android.graphics.Rect()
                                activity.window.decorView.getGlobalVisibleRect(rect)
                                builder.setAutoEnterEnabled(true).setSourceRectHint(rect)
                            }
                            activity.enterPictureInPictureMode(builder.build())
                        }
                    }
                },
                onAccept = onAccept,
                onHangUp = onHangUp
            )
        }
    }

    if (showAudioRoutes) {
        CallAudioRouteSheet(
            availableAudioRoutes = availableAudioRoutes,
            selectedAudioRoute = selectedAudioRoute,
            onSelectAudioRoute = onSelectAudioRoute,
            onDismissRequest = { showAudioRoutes = false },
        )
    }
}

/** 顶部状态条：网络质量药丸 + 群容量 + ICE/重连提示。 */
@Composable
private fun CallStatusBanner(
    callState: CallState,
    networkQuality: NetworkQuality,
    networkReconnecting: Boolean,
    iceStunOnly: Boolean,
    isGroupCall: Boolean,
    participantCount: Int,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = MaodouDesign.Spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (callState == CallState.CONNECTED) {
            NetworkQualityPill(quality = networkQuality)
        }
        if (isGroupCall && participantCount > 0) {
            Text(
                text = stringResource(
                    R.string.call_group_mesh_capacity,
                    participantCount,
                    GroupCallPolicy.MAX_MESH_MEMBERS
                ),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.75f),
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.sm).clip(RoundedCornerShape(MaodouDesign.Radius.md))
                    .background(Color(0x99000000))
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.iconGap)
            )
        }
        AnimatedVisibility(
            visible = iceStunOnly &&
                (callState == CallState.CALLING ||
                    callState == CallState.RINGING ||
                    callState == CallState.CONNECTED),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Text(
                text = stringResource(R.string.call_ice_stun_only),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFFFC107),
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.sm)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                    .background(Color(0xCC000000))
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight)
            )
        }
        AnimatedVisibility(
            visible = networkReconnecting && callState == CallState.CONNECTED,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.sm)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                    .background(Color(0xCC000000))
                    .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.micro)
            ) {
                Icon(
                    Icons.Outlined.SignalCellularConnectedNoInternet0Bar,
                    contentDescription = null,
                    tint = Color(0xFFFFC107),
                    modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.tight))
                Text(
                    stringResource(R.string.call_network_reconnecting),
                    color = Color(0xFFFFC107),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun CallScreenPreview() {
    MaodouchatTheme {
        CallScreen(contactName = "Alex Chen", callType = CallType.AUDIO, callState = CallState.CALLING)
    }
}
