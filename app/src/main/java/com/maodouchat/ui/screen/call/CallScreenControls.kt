package com.maodouchat.ui.screen.call

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.SwitchCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.UnreadRed

/**
 * 通话页底部控制区。
 *
 * 从 `CallScreen.kt` 抽出的原因有两个：那个文件的行数上限已冻结在 451（零余量），
 * 以及控制区本身在四种状态下的排布差异太大（来电双键 / 通话中五键+挂断 / 结束态单键），
 * 混在主界面里读不出「当前是哪一态」。
 *
 * 视觉上统一为「半透明玻璃控件 + 深色渐变背景」：通话页始终是深色场景（远端视频/群网格
 * 会铺满全屏），因此这里不跟随 `MaterialTheme.colorScheme` 的明暗，而是固定白字 + 20% 白底。
 */
@Composable
internal fun CallControls(
    callState: CallState,
    isIncoming: Boolean,
    callType: CallType,
    isMuted: Boolean,
    isVideoOff: Boolean,
    availableAudioRoutes: Set<CallAudioRoute>,
    selectedAudioRoute: CallAudioRoute?,
    onToggleMute: (Boolean) -> Unit,
    onToggleVideo: (Boolean) -> Unit,
    onSwitchCamera: () -> Unit,
    onOpenAudioRoutes: () -> Unit,
    onMinimize: () -> Unit,
    onAccept: () -> Unit,
    onHangUp: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 全面屏手势条：此前底部只留 72dp 固定内边距，三键导航机型上挂断键被压住。
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when {
            isIncoming && callState == CallState.RINGING -> IncomingActions(
                onAccept = onAccept,
                onHangUp = onHangUp
            )
            callState == CallState.CONNECTED -> ConnectedActions(
                callType = callType,
                isMuted = isMuted,
                isVideoOff = isVideoOff,
                availableAudioRoutes = availableAudioRoutes,
                selectedAudioRoute = selectedAudioRoute,
                onToggleMute = onToggleMute,
                onToggleVideo = onToggleVideo,
                onSwitchCamera = onSwitchCamera,
                onOpenAudioRoutes = onOpenAudioRoutes,
                onMinimize = onMinimize,
                onHangUp = onHangUp
            )
            else -> HangUpOnly(onHangUp = onHangUp)
        }
    }
}

@Composable
private fun IncomingActions(onAccept: () -> Unit, onHangUp: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CallFab(
            onClick = onAccept,
            containerColor = Color(0xFF34C759),
            size = 72.dp,
            label = stringResource(R.string.call_accept)
        ) {
            Icon(
                Icons.Filled.Call,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp)
            )
        }
        CallFab(
            onClick = onHangUp,
            containerColor = UnreadRed,
            size = 72.dp,
            label = stringResource(R.string.call_hang_up)
        ) {
            Icon(
                Icons.Filled.CallEnd,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
private fun ConnectedActions(
    callType: CallType,
    isMuted: Boolean,
    isVideoOff: Boolean,
    availableAudioRoutes: Set<CallAudioRoute>,
    selectedAudioRoute: CallAudioRoute?,
    onToggleMute: (Boolean) -> Unit,
    onToggleVideo: (Boolean) -> Unit,
    onSwitchCamera: () -> Unit,
    onOpenAudioRoutes: () -> Unit,
    onMinimize: () -> Unit,
    onHangUp: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CallFab(
                onClick = { onToggleMute(!isMuted) },
                containerColor = if (isMuted) Color.White else GlassControl,
                label = stringResource(if (isMuted) R.string.call_unmute else R.string.call_mute)
            ) {
                Icon(
                    if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = null,
                    tint = if (isMuted) UnreadRed else Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            CallFab(
                onClick = onMinimize,
                containerColor = GlassControl,
                label = stringResource(R.string.call_minimize)
            ) {
                Icon(
                    Icons.Outlined.PictureInPictureAlt,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            if (availableAudioRoutes.isNotEmpty()) {
                CallFab(
                    onClick = onOpenAudioRoutes,
                    containerColor = GlassControl,
                    label = stringResource(R.string.call_audio_route)
                ) {
                    Crossfade(targetState = selectedAudioRoute, label = "audioRouteIcon") { route ->
                        Icon(
                            audioRouteIcon(route),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
            if (callType == CallType.VIDEO) {
                CallFab(
                    onClick = { onToggleVideo(isVideoOff) },
                    containerColor = if (isVideoOff) Color.White else GlassControl,
                    label = stringResource(if (isVideoOff) R.string.call_camera_on else R.string.call_camera_off)
                ) {
                    Icon(
                        if (isVideoOff) Icons.Filled.VideocamOff else Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = if (isVideoOff) UnreadRed else Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                CallFab(
                    onClick = onSwitchCamera,
                    containerColor = GlassControl,
                    label = stringResource(R.string.call_switch_camera)
                ) {
                    Icon(
                        Icons.Filled.SwitchCamera,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }

        // 当前音频路由必须「看得见」：只靠图标，蓝牙/听筒/扬声器在深色底上几乎分不出来。
        if (availableAudioRoutes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassControl)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    audioRouteIcon(selectedAudioRoute),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        R.string.call_audio_route_current,
                        stringResource(audioRouteLabelRes(selectedAudioRoute))
                    ),
                    color = Color.White.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        CallFab(
            onClick = onHangUp,
            containerColor = UnreadRed,
            size = 72.dp,
            label = stringResource(R.string.call_hang_up)
        ) {
            Icon(
                Icons.Filled.CallEnd,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
private fun HangUpOnly(onHangUp: () -> Unit) {
    CallFab(
        onClick = onHangUp,
        containerColor = UnreadRed,
        size = 72.dp,
        label = stringResource(R.string.call_hang_up)
    ) {
        Icon(
            Icons.Filled.CallEnd,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(30.dp)
        )
    }
}

private val GlassControl = Color.White.copy(alpha = 0.18f)

/**
 * 通话页专用圆形按钮。
 *
 * 不用 `FloatingActionButton` 的默认语义：它会把 `contentDescription` 挂在图标上，
 * 而图标本身是装饰（真正的名字在 `label`）。这里把名字提升到按钮节点，
 * 读屏报「静音，按钮」而不是只报一个图标。
 */
@Composable
private fun CallFab(
    onClick: () -> Unit,
    containerColor: Color,
    label: String,
    size: androidx.compose.ui.unit.Dp = 56.dp,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .semantics { contentDescription = label }
            .then(Modifier),
        contentAlignment = Alignment.Center
    ) {
        FloatingActionButton(
            onClick = onClick,
            containerColor = Color.Transparent,
            contentColor = Color.White,
            shape = CircleShape,
            modifier = Modifier.size(size)
        ) { content() }
    }
}

/**
 * 顶部联系人区：头像（呼叫中脉冲）+ 姓名 + 状态行。
 *
 * 状态行按四态给出不同文案：来电响铃 / 去电呼叫 / 通话中（含时长）/ 已结束（含时长），
 * 错误态优先展示具体错误（「对方已拒接」「对方忙线中」「无人接听」「网络不稳定」）。
 */
@Composable
internal fun CallContactHeader(
    contactName: String,
    contactAvatar: String?,
    callType: CallType,
    callState: CallState,
    isIncoming: Boolean,
    isGroupCall: Boolean,
    duration: String,
    isInitializing: Boolean,
    nativeDownloadProgress: Int,
    errorMessage: String?,
    pulseScale: Float,
    onDismissError: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!isGroupCall) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        val active = callState == CallState.CALLING || callState == CallState.RINGING
                        scaleX = if (active) pulseScale else 1f
                        scaleY = if (active) pulseScale else 1f
                    }
            ) {
                Avatar(name = contactName, avatarUrl = contactAvatar, size = AvatarSize.LG)
            }
            Spacer(Modifier.height(18.dp))
        }
        Text(
            contactName,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                errorMessage != null -> errorMessage
                isInitializing && nativeDownloadProgress in 1..99 ->
                    stringResource(R.string.call_webrtc_downloading, nativeDownloadProgress)
                isInitializing -> stringResource(R.string.call_establishing)
                callState == CallState.CALLING ->
                    stringResource(if (callType == CallType.VIDEO) R.string.call_calling_video else R.string.call_calling)
                callState == CallState.RINGING ->
                    stringResource(if (isIncoming) R.string.call_incoming_ringing else R.string.call_remote_ringing)
                callState == CallState.CONNECTED ->
                    stringResource(if (callType == CallType.AUDIO) R.string.call_status_audio else R.string.call_status_video)
                callState == CallState.DISCONNECTED -> stringResource(R.string.call_ended)
                else -> ""
            },
            style = MaterialTheme.typography.bodyLarge,
            color = if (errorMessage != null) UnreadRed else Color.White.copy(alpha = 0.72f),
            textAlign = TextAlign.Center
        )
        // 通话中/已结束把时长单独放大展示：此前时长埋在「语音通话中 00:12」整句里，扫不出来。
        if (callState == CallState.CONNECTED || callState == CallState.DISCONNECTED) {
            Spacer(Modifier.height(4.dp))
            Text(
                duration,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium),
                color = Color.White
            )
        }
        if (errorMessage != null) {
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onDismissError,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.chat_acknowledge), color = Color.White)
            }
        }
    }
}
