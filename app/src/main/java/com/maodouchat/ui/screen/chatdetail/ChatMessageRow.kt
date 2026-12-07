package com.maodouchat.ui.screen.chatdetail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.isMessageGestureEligible
import com.maodouchat.domain.conversation.shouldTriggerSwipeReply
import com.maodouchat.domain.messaging.MessageSwipeReplyPolicy
import com.maodouchat.domain.messaging.displayedTranslation
import com.maodouchat.ui.component.MessageBubble
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MotionTokens
import com.maodouchat.ui.theme.listItemEnter
import com.maodouchat.ui.theme.Primary
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatMessageRow(
    state: ChatMessageRowState,
    onImageClick: (Message) -> Unit,
    onVideoClick: (Message) -> Unit,
    onReply: (Message) -> Unit,
    onReplyPreviewClick: (Message) -> Unit,
    onBoundsMeasured: (IntOffset, IntSize) -> Unit,
    onFileClick: (Message) -> Unit,
    onPauseFileTransfer: (String) -> Unit,
    onResumeFileTransfer: (String) -> Unit,
    onCancelFileTransfer: (String) -> Unit,
    onRequestMediaAttachment: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRequestVoiceTranscript: ((String) -> Unit)? = null,
    onCopyVoiceTranscript: ((String) -> Unit)? = null,
    onDismissSafety: (() -> Unit)?,
    onQuickReaction: (Message) -> Unit,
    onReactionClick: (Message, String) -> Unit = { _, _ -> },
    onPollVote: (String, Int) -> Unit = { _, _ -> },
    onViewOnceOpened: (String) -> Unit = {},
    onRevealSpoiler: (String) -> Unit = {},
    onInlineKeyboardClick: (String, String) -> Unit = { _, _ -> },
    onToggleSelection: (Message) -> Unit,
    onLongPress: (Message) -> Unit,
    /** 点击「等待对方设备」提示：打开解释弹窗，而不是把消息误报成发送失败。 */
    onWaitingDeviceClick: ((Message) -> Unit)? = null,
    /** 1.17：点击消息内联系人名片 → 打开该用户资料。 */
    onContactCardClick: ((String) -> Unit)? = null,
    /** 1.44：点击消息发送者名称 → 打开其资料。 */
    onSenderClick: ((String) -> Unit)? = null,
    /** 1.51：点击已读状态图标（✓✓）→ 打开阅读详情。 */
    onStatusClick: ((Message) -> Unit)? = null
) {
    val message = state.message
    val motion = LocalMotionSettings.current
    val highlightProgress by animateFloatAsState(
        targetValue = if (state.isSearchHit) 1f else 0f,
        animationSpec = motion.springSpec(dampingRatio = 0.62f, stiffness = 360f),
        label = "messageSearchHighlight"
    )
    val highlightScale by animateFloatAsState(
        targetValue = if (state.isSearchHit) 1.015f else 1f,
        animationSpec = motion.springSpec(dampingRatio = 0.58f, stiffness = 420f),
        label = "messageSearchHighlightScale"
    )
    val shouldAnimateEntry = motion.animationsEnabled && state.animateEntry
    var visible by remember(message.id) { mutableStateOf(!shouldAnimateEntry) }
    LaunchedEffect(message.id, shouldAnimateEntry) { visible = true }

    AnimatedVisibility(
        visible = visible && !state.isAnimatingRemoval,
        enter = motion.listItemEnter() +
            scaleIn(tween(motion.duration(MotionTokens.Emphasized)), initialScale = 0.97f),
        exit = fadeOut(tween(motion.duration(MotionTokens.Fast))) +
            shrinkVertically(tween(motion.duration(MotionTokens.Fast))),
        modifier = modifier
    ) {
        if (message.type == MessageType.NUDGE) {
            MessageBubble(
                message = message,
                isOwnMessage = state.isOwn,
                senderName = state.senderName,
                memberRole = state.memberRole,
                isGroupChat = state.isGroupChat,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs)
            )
            return@AnimatedVisibility
        }

        val gestureEligible = isMessageGestureEligible(message.type)
        val swipeOffsetPx = remember(message.id) { mutableFloatStateOf(0f) }
        // 回复指示器只在「这一行真的被拖过」之后才组合：没拖过的行（滚动时的绝大多数）
        // 不为它付 4 个 scope 的冷组合预算。拖过一次后常驻，保证回弹/再次拖动时动画连续。
        val swipeFeedbackUsed = remember(message.id) { mutableStateOf(false) }
        var crossedReplyThreshold by remember(message.id) { mutableStateOf(false) }
        val replyThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
        val maxSwipePx = with(LocalDensity.current) { 76.dp.toPx() }
        // 只拿 State，不在组合期读 `.value`：弹簧每推进一帧都会写这个状态，
        // 组合期读一次就等于「回弹期间整行逐帧重组」（实测 30 帧 78 次 scope）。
        // 所有读点都在 graphicsLayer / drawBehind 的 lambda 里（绘制阶段）。
        val displayedSwipeOffset = animateFloatAsState(
            targetValue = swipeOffsetPx.floatValue,
            animationSpec = motion.springSpec(dampingRatio = 0.82f, stiffness = 620f),
            label = "messageSwipeReply"
        )
        val haptic = LocalHapticFeedback.current
        val hapticContext = LocalContext.current
        val replyActionLabel = stringResource(R.string.message_reply)
        val reactActionLabel = stringResource(R.string.chat_quick_react)
        val selectActionLabel = stringResource(R.string.chat_select_message)

        Box(modifier = Modifier.fillMaxWidth()) {
            // 左滑露出的回复图标（对标 Telegram 手势反馈）
            if (gestureEligible && swipeFeedbackUsed.value) {
                SwipeReplyIndicator(
                    offsetPx = { displayedSwipeOffset.value },
                    thresholdPx = replyThresholdPx,
                    label = replyActionLabel,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = MaodouDesign.Spacing.compact)
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = if (state.isOwn) Alignment.End else Alignment.Start
            ) {
            MessageBubble(
                message = message,
                isOwnMessage = state.isOwn,
                showAvatar = state.showAvatar && !state.isOwn,
                showSenderName = state.showSenderName && !state.isOwn,
                isGroupEdge = state.isGroupEdge,
                senderName = state.senderName,
                memberRole = state.memberRole,
                isGroupChat = state.isGroupChat,
                mentionedUserIds = message.meta.mentions,
                replyToPreview = state.replyToPreview,
                onImageClick = onImageClick,
                onVideoClick = onVideoClick,
                onReply = null,
                onReplyPreviewClick = onReplyPreviewClick,
                onBoundsMeasured = onBoundsMeasured,
                onFileClick = onFileClick,
                voiceTranscript = message.meta.voiceTranscript,
                isVoiceTranscribing = state.isVoiceTranscribing,
                onRequestVoiceTranscript = onRequestVoiceTranscript,
                onCopyVoiceTranscript = onCopyVoiceTranscript,
                translationText = message.meta.displayedTranslation(),
                isTranslating = state.isTranslating,
                isAiAssisted = message.meta.aiAssisted,
                currentUserId = state.currentUserId,
                fileTransferProgress = state.fileTransferProgress,
                fileTransferState = state.fileTransferState,
                fileTransferError = state.fileTransferError,
                onPauseFileTransfer = onPauseFileTransfer,
                onResumeFileTransfer = onResumeFileTransfer,
                onCancelFileTransfer = onCancelFileTransfer,
                onRequestMediaAttachment = onRequestMediaAttachment,
                mediaDownloadFailed = state.mediaDownloadFailed,
                safetyWarning = state.safetyWarning,
                onDismissSafety = onDismissSafety,
                onReactionClick = { emoji -> onReactionClick(message, emoji) },
                onPollVote = onPollVote,
                onRevealSpoiler = onRevealSpoiler,
                onViewOnceOpened = onViewOnceOpened,
                onInlineKeyboardClick = { msgId, data ->
                    onInlineKeyboardClick(msgId, data)
                },
                onContactCardClick = onContactCardClick,
                onSenderClick = onSenderClick,
                showStatusIcon = false,
                onStatusClick = onStatusClick,
                secretChatId = state.secretChatId,
                modifier = Modifier
                    // 绘制阶段读：滑动位移 + 搜索高亮缩放（都不进组合）
                    .graphicsLayer {
                        translationX = displayedSwipeOffset.value
                        scaleX = highlightScale
                        scaleY = highlightScale
                    }
                    .pointerInput(message.id, state.selectionMode, gestureEligible) {
                        if (gestureEligible && !state.selectionMode) {
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    swipeFeedbackUsed.value = true
                                    swipeOffsetPx.floatValue = MessageSwipeReplyPolicy.clampSwipeOffset(
                                        swipeOffsetPx.floatValue + dragAmount,
                                        maxSwipePx,
                                    )
                                    val crossed = shouldTriggerSwipeReply(swipeOffsetPx.floatValue, replyThresholdPx)
                                    if (crossed && !crossedReplyThreshold) {
                                        com.maodouchat.util.HapticGate.perform(hapticContext, haptic, HapticFeedbackType.TextHandleMove)
                                    }
                                    crossedReplyThreshold = crossed
                                },
                                onDragCancel = {
                                    swipeOffsetPx.floatValue = 0f
                                    crossedReplyThreshold = false
                                },
                                onDragEnd = {
                                    if (shouldTriggerSwipeReply(swipeOffsetPx.floatValue, replyThresholdPx)) {
                                        com.maodouchat.util.HapticGate.perform(hapticContext, haptic, HapticFeedbackType.LongPress)
                                        onReply(message)
                                    }
                                    swipeOffsetPx.floatValue = 0f
                                    crossedReplyThreshold = false
                                }
                            )
                        }
                    }
                    .background(
                        if (state.isSelected) Primary.copy(alpha = 0.20f)
                        else Primary.copy(alpha = 0.16f * highlightProgress),
                        MaodouDesign.DesignShapes.pill
                    )
                    .padding(vertical = MaodouDesign.Elevation.subtle)
                    .semantics {
                        customActions = buildList {
                            if (gestureEligible) {
                                add(CustomAccessibilityAction(replyActionLabel) { onReply(message); true })
                                add(CustomAccessibilityAction(reactActionLabel) { onQuickReaction(message); true })
                            }
                            add(CustomAccessibilityAction(selectActionLabel) { onToggleSelection(message); true })
                        }
                    }
                    .combinedClickable(
                        onClick = { if (state.selectionMode) onToggleSelection(message) },
                        onDoubleClick = if (gestureEligible && !state.selectionMode) {
                            { onQuickReaction(message) }
                        } else null,
                        onLongClick = {
                            if (state.selectionMode) onToggleSelection(message) else onLongPress(message)
                        }
                    )
            )
                if (state.waitingForDevice && state.isOwn) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                        modifier = Modifier.padding(
                            top = MaodouDesign.Spacing.xxs,
                            end = MaodouDesign.Spacing.rowGutter,
                        ).then(
                            if (onWaitingDeviceClick != null) {
                                Modifier.clickable { onWaitingDeviceClick(message) }
                            } else {
                                Modifier
                            },
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
                        )
                        Text(
                            text = stringResource(R.string.chat_send_waiting_device),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MessageActionRow(
                    message = message,
                    isOwnMessage = state.isOwn,
                    isGroupChat = state.isGroupChat,
                    groupReadCount = state.groupReadCount,
                    onStatusClick = onStatusClick
                )
            }
        }
    }
}

/**
 * 左滑露出的回复图标。
 *
 * 进度（位移 → 0..1）和缩放都在 `graphicsLayer` / `drawBehind` 里从 `offsetPx` 现算：
 * 组合期一次都不读动画值，弹簧回弹的每一帧只重画这一小块，不重组整行。
 * 旧写法在组合期算 `replyProgress`、把 scale 目标喂给第二个 `animateFloatAsState`、
 * 还要读位移决定图标底色——30 帧回弹实测重组 78 次。
 */
@Composable
private fun SwipeReplyIndicator(
    offsetPx: () -> Float,
    thresholdPx: Float,
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(MaodouDesign.Size.actionButton)
            // 静止时 alpha=0 也常驻在组合里；别让读屏念一个看不见的回复按钮
            // （气泡本身已有「回复」自定义无障碍动作）。
            .semantics { invisibleToUser() }
            .graphicsLayer {
                val offset = offsetPx()
                alpha = MessageSwipeReplyPolicy.replyProgress(offset, thresholdPx)
                val scale = MessageSwipeReplyPolicy.replyIconScale(offset, thresholdPx)
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                val reached = abs(offsetPx()) >= thresholdPx
                drawCircle(if (reached) Primary else Primary.copy(alpha = 0.55f))
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.Reply,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
        )
    }
}
