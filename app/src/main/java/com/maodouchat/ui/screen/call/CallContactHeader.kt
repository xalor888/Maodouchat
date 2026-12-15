package com.maodouchat.ui.screen.call

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.UnreadRed

/** 全屏通话对端头像探针：几何测试用（`CallScreenGeometryTest`）。 */
internal const val CallPeerAvatarTestTag = "callPeerAvatar"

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
                    .size(MaodouDesign.Size.callPeerAvatar)
                    // 对端头像外圈发丝描边：深色渐变背景上给出边界，避免头像与远端视频融成一片。
                    .border(
                        width = MaodouDesign.Stroke.bubbleBorder,
                        color = Color.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                    )
                    .graphicsLayer {
                        val active = callState == CallState.CALLING || callState == CallState.RINGING
                        scaleX = if (active) pulseScale else 1f
                        scaleY = if (active) pulseScale else 1f
                    }
            ) {
                Avatar(
                    name = contactName,
                    avatarUrl = contactAvatar,
                    size = AvatarSize.CALL_PEER,
                    modifier = Modifier.testTag(CallPeerAvatarTestTag)
                )
            }
            Spacer(Modifier.height(MaodouDesign.Spacing.lg))
        }
        Text(
            contactName,
            style = CallPeerNameStyle,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(Modifier.height(MaodouDesign.Spacing.tight))
        if (callState == CallState.CONNECTED && errorMessage == null) {
            // 通话中：类型 + 时长必须是**一个**文本节点（`CallScreenUiTest` 用
            // `R.string.call_audio_connected` 的整句去匹配，拆成两个 Text 就找不到了）。
            // 视觉上仍把时长放大——用 AnnotatedString 给末段套大字号，语义上仍是同一句。
            val full = stringResource(
                if (callType == CallType.AUDIO) R.string.call_audio_connected else R.string.call_video_connected,
                duration
            )
            val annotated = remember(full, duration) {
                buildAnnotatedString {
                    append(full)
                    if (duration.isNotEmpty() && full.endsWith(duration)) {
                        addStyle(
                            CallDurationEmphasisSpanStyle,
                            start = full.length - duration.length,
                            end = full.length
                        )
                    }
                }
            }
            Text(
                annotated,
                style = CallStatusStyle,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center
            )
        } else {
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
                    callState == CallState.DISCONNECTED -> stringResource(R.string.call_ended)
                    else -> ""
                },
                style = CallStatusStyle,
                color = if (errorMessage != null) UnreadRed else Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center
            )
            // 已结束时单独放大时长（通话中已并进上面那一句）。
            if (callState == CallState.DISCONNECTED) {
                Spacer(Modifier.height(MaodouDesign.Spacing.xs))
                Text(
                    duration,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium),
                    color = Color.White
                )
            }
        }
        if (errorMessage != null) {
            Spacer(Modifier.height(MaodouDesign.Spacing.tight))
            TextButton(
                onClick = onDismissError,
                modifier = Modifier.heightIn(min = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(stringResource(R.string.chat_acknowledge), color = Color.White)
            }
        }
    }
}
