package com.maodouchat.ui.screen.call

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.SwitchCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallAudioRoute
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.theme.UnreadRed
import com.maodouchat.ui.theme.MaodouDesign

/** 通话页按钮探针：几何测试用（`CallScreenGeometryTest`）。 */
internal const val CallControlMuteTestTag = "callControlMute"
internal const val CallHangUpTestTag = "callHangUp"
internal const val CallAcceptTestTag = "callAccept"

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
    onHangUp: () -> Unit,
    showDismissAction: Boolean = false,
    dismissLabel: String = "",
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 全面屏手势条：此前底部只留 72dp 固定内边距，三键导航机型上挂断键被压住。
            .navigationBarsPadding()
            .padding(
                horizontal = MaodouDesign.Spacing.sectionGap,
                vertical = MaodouDesign.Spacing.lg
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.rowGutter)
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
            callState == CallState.DISCONNECTED && showDismissAction -> DismissOnly(
                label = dismissLabel.ifBlank { stringResource(R.string.call_rating_close) },
                onDismiss = onHangUp,
            )
            else -> HangUpOnly(onHangUp = onHangUp)
        }
    }
}

@Composable
private fun IncomingActions(onAccept: () -> Unit, onHangUp: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sectionGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CallFab(
            onClick = onAccept,
            containerColor = Color(0xFF34C759),
            size = MaodouDesign.Size.callAcceptDeclineButton,
            label = stringResource(R.string.call_accept),
            testTag = CallAcceptTestTag
        ) {
            Icon(
                Icons.Filled.Call,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(MaodouDesign.Size.actionButton)
            )
        }
        CallFab(
            onClick = onHangUp,
            containerColor = UnreadRed,
            size = MaodouDesign.Size.callAcceptDeclineButton,
            label = stringResource(R.string.call_hang_up),
            testTag = CallHangUpTestTag
        ) {
            Icon(
                Icons.Filled.CallEnd,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(MaodouDesign.Size.actionButton)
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
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.rowGutter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CallFab(
                onClick = { onToggleMute(!isMuted) },
                containerColor = if (isMuted) Color.White else GlassControl,
                label = stringResource(if (isMuted) R.string.call_unmute else R.string.call_mute),
                testTag = CallControlMuteTestTag
            ) {
                Icon(
                    if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = null,
                    tint = if (isMuted) UnreadRed else Color.White,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium)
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
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium)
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
                            modifier = Modifier.size(MaodouDesign.Size.iconMedium)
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
                        modifier = Modifier.size(MaodouDesign.Size.iconMedium)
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
                        modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                    )
                }
            }
        }

        // 当前音频路由必须「看得见」：只靠图标，蓝牙/听筒/扬声器在深色底上几乎分不出来。
        if (availableAudioRoutes.isNotEmpty()) {
            Spacer(Modifier.height(MaodouDesign.Spacing.compact))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                    .background(GlassControl)
                    .padding(
                        horizontal = MaodouDesign.Spacing.md,
                        vertical = MaodouDesign.Spacing.tight
                    )
            ) {
                Icon(
                    audioRouteIcon(selectedAudioRoute),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator)
                )
                Spacer(Modifier.width(MaodouDesign.Spacing.tight))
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

        Spacer(Modifier.height(MaodouDesign.Spacing.lg))
        CallFab(
            onClick = onHangUp,
            containerColor = UnreadRed,
            size = MaodouDesign.Size.callEndButton,
            label = stringResource(R.string.call_hang_up),
            testTag = CallHangUpTestTag
        ) {
            Icon(
                Icons.Filled.CallEnd,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(MaodouDesign.Size.actionButton)
            )
        }
    }
}

internal const val CallDismissTestTag = "callDismiss"

@Composable
private fun DismissOnly(label: String, onDismiss: () -> Unit) {
    CallFab(
        onClick = onDismiss,
        containerColor = GlassControl,
        size = MaodouDesign.Size.callEndButton,
        label = label,
        testTag = CallDismissTestTag
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(MaodouDesign.Size.actionButton)
        )
    }
}

@Composable
private fun HangUpOnly(onHangUp: () -> Unit) {
    CallFab(
        onClick = onHangUp,
        containerColor = UnreadRed,
        size = MaodouDesign.Size.callEndButton,
        label = stringResource(R.string.call_hang_up),
        testTag = CallHangUpTestTag
    ) {
        Icon(
            Icons.Filled.CallEnd,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(MaodouDesign.Size.actionButton)
        )
    }
}

private val GlassControl = Color.White.copy(alpha = 0.18f)

/**
 * 通话页专用圆形按钮。
 *
 * 不用 `FloatingActionButton`：它的点击语义在内部节点上，外层的 `contentDescription`
 * 挂不到同一个节点，读屏会报出一个「没有名字的按钮」（`callScreenSemanticsAreClean` 就是这么红的）。
 * 这里点击、名字、角色全部落在同一个 `Box` 上，读屏报「静音，按钮」而不是只报一个图标。
 */
@Composable
private fun CallFab(
    onClick: () -> Unit,
    containerColor: Color,
    label: String,
    // 通话中控制键 53.5dp：TG `ui/Components/voip/VoIpSwitchLayout.java:256` 的 ITEM_SIZE 52
    // 加上帧的 1.5dp（`:57`、`:151`）。改前用 M3 的 primaryButtonHeight 56dp。
    size: androidx.compose.ui.unit.Dp = MaodouDesign.Size.callControlButton,
    testTag: String? = null,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(onClick = onClick, role = Role.Button)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) { content() }
}
