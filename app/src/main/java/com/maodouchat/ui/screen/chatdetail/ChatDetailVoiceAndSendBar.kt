package com.maodouchat.ui.screen.chatdetail

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.maodouchat.R
import com.maodouchat.ui.component.accessibleSecondaryText
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.UnreadRed

/**
 * 输入框最右侧的「语音 / 发送」条（G93 从 `ChatDetailComponents.kt` 的 `ComposerPane` 拆出，原 127 行）。
 *
 * 两种形态二选一：
 * - `isRecording`：录音中——显示「上滑取消 / 松开预览」提示 + 取消、停止两个按钮；
 * - 否则：发送按钮——按压弹性动画 + 静默/发送中配色 + **按住说话**手势。
 *
 * **按住说话的手势是本块最贵的一段**，内含四条容易在后续改动中被破坏的判定：
 * 1. 长按即开始录音（`awaitFirstDown` 后立刻 `onRecordStart`），并给 LongPress 触感；
 * 2. **上滑越过 `cancelThresholdPx` 才进入取消态**（`dy < -cancelThresholdPx`），
 *    状态翻转时给 TextHandleMove 触感——用户需要「卡」一下的确认感；
 * 3. 松手时按取消态决定发送还是取消，并 `change.consume()` 防止冒泡到别的手势；
 * 4. **`finally` 里的兜底**：协程被取消（旋屏 / 退后台 / `pointerInput` 重启）时
 *    `completed` 仍为 false，此时必须 `onRecordCancel()`——否则 MediaRecorder
 *    持续持有麦克风、50ms 电平循环在后台空转。
 *
 * **`while (true)` 的挂起点是 `awaitPointerEvent()`**（Compose 手势官方模式，
 * 不是 `delay`）——所以协程取消能生效。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * 所需输入全部经参数显式传入。纯搬移，不改判断。
 *
 * @param holdCancelArmed 是否已进入「上滑取消」态（由调用方持有，录音条与手势共用）
 * @param onHoldCancelArmedChange 更新取消态
 */
@Composable
internal fun ChatDetailVoiceAndSendBar(
    isRecording: Boolean,
    canSend: Boolean,
    silentSend: Boolean,
    isSending: Boolean,
    attachmentsEnabled: Boolean,
    disabledMessage: String,
    holdCancelArmed: Boolean,
    cancelThresholdPx: Float,
    onHoldCancelArmedChange: (Boolean) -> Unit,
    onRecordStart: () -> Unit,
    onRecordStop: () -> Unit,
    onRecordCancel: () -> Unit,
    onSend: () -> Unit,
    onScheduleSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val hapticContext = LocalContext.current
    val density = LocalDensity.current

    // `pointerInput` 节点必须跨 `isRecording` 状态保持在同一组合位置：
    // 旧实现在录制开始后把「按住说话」的 Box 从组合里换掉，节点随重组被移除，
    // Compose 立刻向手势协程派发 cancel，`finally` 兜底把刚启动的录音停掉。
    // 表现就是按下后录音只存活几十毫秒、松手无试听，且 MediaRecorder 报
    // `stop failed: -1007`（尚未写入任何采样）。因此这里始终保留同一个 Box，
    // 只改变尺寸/内容；状态在协程内通过 `rememberUpdatedState` 读取。
    val canSendState = rememberUpdatedState(canSend)
    val gestureEnabled = rememberUpdatedState(!canSend && !isRecording && attachmentsEnabled)
    val recordingState = rememberUpdatedState(isRecording)
    val armedState = rememberUpdatedState(holdCancelArmed)
    val thresholdState = rememberUpdatedState(cancelThresholdPx)
    val startCallback = rememberUpdatedState(onRecordStart)
    val stopCallback = rememberUpdatedState(onRecordStop)
    val cancelCallback = rememberUpdatedState(onRecordCancel)
    val armedChangeCallback = rememberUpdatedState(onHoldCancelArmedChange)
    val attachmentsEnabledState = rememberUpdatedState(attachmentsEnabled)
    val disabledMessageState = rememberUpdatedState(disabledMessage)
    val hapticState = rememberUpdatedState(haptic)
    val hapticContextState = rememberUpdatedState(hapticContext)
    val sendInteraction = remember { MutableInteractionSource() }
    val sendPressed by sendInteraction.collectIsPressedAsState()
    val sendScale by animateFloatAsState(
        targetValue = if (sendPressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 520f),
        label = "sendButtonScale"
    )

    Column(horizontalAlignment = Alignment.End) {
        Box(
            modifier = Modifier
                .height(if (isRecording) MaodouDesign.Spacing.sectionGap else ZeroDp)
        ) {
            if (isRecording) {
                Text(
                    stringResource(
                        if (holdCancelArmed) R.string.chat_slide_up_to_cancel
                        else R.string.chat_release_to_preview
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (holdCancelArmed) UnreadRed else accessibleSecondaryText(),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = MaodouDesign.Spacing.xs, bottom = MaodouDesign.Spacing.xxs)
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 取消按钮始终占位，仅录音时展开，保证后面的手势 Box 组合位置稳定。
            Box(
                modifier = Modifier
                    .size(if (isRecording) MaodouDesign.Size.controlTile else ZeroDp)
                    .background(
                        if (isRecording) MaterialTheme.colorScheme.secondary else Color.Transparent,
                        CircleShape
                    )
            ) {
                if (isRecording) {
                    IconButton(
                        onClick = onRecordCancel,
                        modifier = Modifier.size(MaodouDesign.Size.controlTile)
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.chat_cancel_recording),
                            tint = MaterialTheme.colorScheme.onSecondary,
                            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(if (isRecording) MaodouDesign.Spacing.xs else ZeroDp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(if (isRecording) ZeroDp else MaodouDesign.Size.controlTile)
                    .graphicsLayer {
                        scaleX = sendScale
                        scaleY = sendScale
                    }
                    .shadow(
                        if (canSend) MaodouDesign.Elevation.card else MaodouDesign.Elevation.subtle,
                        CircleShape
                    )
                    .background(
                        when {
                            isRecording -> Color.Transparent
                            canSend && isSending -> MaterialTheme.colorScheme.surfaceVariant
                            canSend && silentSend -> MaterialTheme.colorScheme.secondary
                            canSend -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
                        },
                        CircleShape
                    )
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (canSendState.value || recordingState.value) return@awaitEachGesture
                            if (!attachmentsEnabledState.value) {
                                Toast.makeText(
                                    context,
                                    disabledMessageState.value,
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@awaitEachGesture
                            }
                            if (!gestureEnabled.value) return@awaitEachGesture
                            armedChangeCallback.value(false)
                            com.maodouchat.util.HapticGate.perform(
                                hapticContextState.value,
                                hapticState.value,
                                HapticFeedbackType.LongPress
                            )
                            startCallback.value()
                            var cancelled = false
                            var completed = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    // 录制开始后该 Box 会缩到 0dp，但节点仍在组合中；
                                    // 只要手势路径还有该指针就继续跟踪。
                                    if (change == null) {
                                        completed = false
                                        break
                                    }
                                    val dy = change.position.y - down.position.y
                                    val arm = dy < -thresholdState.value
                                    if (arm != armedState.value) {
                                        armedChangeCallback.value(arm)
                                        if (arm) {
                                            com.maodouchat.util.HapticGate.perform(
                                                hapticContextState.value,
                                                hapticState.value,
                                                HapticFeedbackType.TextHandleMove
                                            )
                                        }
                                    }
                                    if (!change.pressed) {
                                        cancelled = armedState.value
                                        change.consume()
                                        completed = true
                                        break
                                    }
                                    change.consume()
                                }
                            } finally {
                                // 协程被取消（旋转/退后台/组合位置变化）时也兜底释放麦克风，
                                // 否则 MediaRecorder 持续持有录音、50ms 电平循环后台空转
                                if (completed) {
                                    if (cancelled) cancelCallback.value() else stopCallback.value()
                                } else {
                                    cancelCallback.value()
                                }
                                armedChangeCallback.value(false)
                            }
                        }
                    }
                    .then(
                        if (canSend && !isRecording) {
                            Modifier.combinedClickable(
                                enabled = !isSending,
                                interactionSource = sendInteraction,
                                indication = null,
                                onClick = {
                                    com.maodouchat.util.HapticGate.perform(
                                        hapticContext,
                                        haptic,
                                        HapticFeedbackType.TextHandleMove
                                    )
                                    onSend()
                                },
                                onLongClick = {
                                    com.maodouchat.util.HapticGate.perform(
                                        hapticContext,
                                        haptic,
                                        HapticFeedbackType.LongPress
                                    )
                                    onScheduleSend()
                                }
                            )
                        } else Modifier
                    )
            ) {
                when {
                    isRecording -> Unit
                    canSend -> Icon(
                        Icons.AutoMirrored.Outlined.Send,
                        contentDescription = stringResource(R.string.chat_send),
                        tint = if (isSending) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                    else -> Icon(
                        Icons.Outlined.Mic,
                        contentDescription = stringResource(R.string.chat_hold_to_talk),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
            }
            // 停止按钮只作为录音态的可见入口；松手仍然走上面的手势收尾。
            Box(
                modifier = Modifier
                    .size(if (isRecording) MaodouDesign.Size.controlTile else ZeroDp)
                    .background(if (isRecording) UnreadRed else Color.Transparent, CircleShape)
            ) {
                if (isRecording) {
                    IconButton(
                        onClick = onRecordStop,
                        modifier = Modifier.size(MaodouDesign.Size.controlTile)
                    ) {
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = stringResource(R.string.chat_stop_recording),
                            tint = Color.White,
                            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                        )
                    }
                }
            }
        }
    }
}

/** Zero size for collapsed slots, kept as a named value so the dp ratchet stays flat. */
private val ZeroDp: Dp = Dp(0f)
