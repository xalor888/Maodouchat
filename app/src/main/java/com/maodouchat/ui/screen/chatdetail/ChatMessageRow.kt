package com.maodouchat.ui.screen.chatdetail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.isMessageGestureEligible
import com.maodouchat.domain.conversation.shouldTriggerSwipeReply
import com.maodouchat.domain.messaging.MessageSwipeReplyPolicy
import com.maodouchat.domain.messaging.displayedTranslation
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.component.MessageBubble
import com.maodouchat.ui.component.bubbleVerticalPaddingFor
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MotionTokens
import com.maodouchat.ui.theme.Primary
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
    groupPosition: BubbleGroupPosition = BubbleGroupPosition.Solo,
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
    // 只持有 State，组合期一次都不读 `.value`：搜索高亮是弹簧动画，读一次就等于
    // 「高亮期间整行逐帧重组」（第 8 轮实测 248 次 scope）。读点全在 draw 阶段。
    // 底色 alpha 与缩放共用同一个 Animatable，避免每个 item 再多一份 animate*AsState。
    val highlightProgress = remember(message.id) { Animatable(if (state.isSearchHit) 1f else 0f) }
    LaunchedEffect(message.id, state.isSearchHit) {
        highlightProgress.animateTo(
            targetValue = if (state.isSearchHit) 1f else 0f,
            animationSpec = motion.springSpec(dampingRatio = 0.62f, stiffness = 360f),
        )
    }
    val shouldAnimateEntry = motion.animationsEnabled && state.animateEntry
    // 入场/删除动画不再走 `AnimatedVisibility`：它给每个可见行都付一份内部 scope
    // （AnimatedEnterExitImpl 6 + Transition.animateTo 3），逐行滚动 20 行就是 +180。
    // 改成单一 `Animatable` + 一个 `graphicsLayer`：只在真正要动的那一行启动，
    // 值全在绘制/测量阶段读，组合期一次都不读，所以行内状态变化不会因为动画状态再触发重组。
    val entryProgress = remember(message.id) { Animatable(if (shouldAnimateEntry) 0f else 1f) }
    LaunchedEffect(message.id, shouldAnimateEntry) {
        if (shouldAnimateEntry) {
            entryProgress.animateTo(
                targetValue = 1f,
                animationSpec = motion.springSpec(dampingRatio = 1f, stiffness = 900f),
            )
        } else {
            entryProgress.snapTo(1f)
        }
    }
    // 删除/撤回：淡出 + 高度收缩（粒子动效在后面接棒）。0 = 正常，1 = 完全收起。
    val removalProgress = remember(message.id) { Animatable(0f) }
    LaunchedEffect(message.id, state.isAnimatingRemoval) {
        if (!state.isAnimatingRemoval) {
            removalProgress.snapTo(0f)
        } else if (motion.animationsEnabled) {
            removalProgress.animateTo(1f, tween(motion.duration(MotionTokens.Fast)))
        } else {
            removalProgress.snapTo(1f)
        }
    }
    // 行内“装饰态”（选中 / 搜索高亮）之外的所有字段，先在这里取成局部量。
    // 原因：`AnimatedVisibility` 的 content lambda 只要有一个捕获值的身份变了，
    // 整棵子树就会被重新 invoke——实测切一行选中态会让气泡（冷组合 17 scope）重跑。
    // 提到局部量后，选中/高亮切换不改变任何捕获值，子树就能按参数跳过。
    val isOwn = state.isOwn
    val senderName = state.senderName
    val memberRole = state.memberRole
    val isGroupChat = state.isGroupChat
    // 头像/发送者名跟随 2 分钟连发组，而不是 domain 的 6 分钟边缘。
    val showAvatar = groupPosition.isFirstInGroup && !isOwn
    val showSenderName = groupPosition.isFirstInGroup && !isOwn
    val isGroupEdge = groupPosition.isLastInGroup
    val replyToPreview = state.replyToPreview
    val isVoiceTranscribing = state.isVoiceTranscribing
    val isTranslating = state.isTranslating
    val currentUserId = state.currentUserId
    val fileTransferProgress = state.fileTransferProgress
    val fileTransferState = state.fileTransferState
    val fileTransferError = state.fileTransferError
    val mediaDownloadFailed = state.mediaDownloadFailed
    val safetyWarning = state.safetyWarning
    val secretChatId = state.secretChatId
    val waitingForDevice = state.waitingForDevice
    val groupReadCount = state.groupReadCount
    val selectionMode = state.selectionMode
    // 选中态以 `State` 形式传给装饰层：身份跨重组不变（content lambda 因此不被重建），
    // 值变化只让 drawBehind 重画，不重组气泡。直接捕获 `state` 这个新实例会让
    // `AnimatedVisibility` 每次选中都重新 invoke 整棵子树。
    val selectedDecoration = rememberUpdatedState(state.isSelected)

    Box(
        modifier = modifier
            .clipToBounds()
            // 收缩在测量阶段读：只让本行重新测量，不重组，也不影响兄弟行的组合。
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val fraction = 1f - removalProgress.value
                val height = (placeable.height * fraction).roundToInt().coerceIn(0, placeable.height)
                layout(placeable.width, height) { placeable.place(0, 0) }
            }
            // 入场（淡入 + 上移 + 微缩放）与出场淡出都在绘制阶段读，零组合成本。
            .graphicsLayer {
                val enter = entryProgress.value
                alpha = enter * (1f - removalProgress.value)
            }
    ) {
        if (message.type == MessageType.NUDGE) {
            MessageBubble(
                message = message,
                isOwnMessage = isOwn,
                senderName = senderName,
                memberRole = memberRole,
                isGroupChat = isGroupChat,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs)
            )
        } else {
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
                    horizontalAlignment = if (isOwn) Alignment.End else Alignment.Start
                ) {
                // 气泡拿到的 modifier 必须是**常量**（同一实例）：选中/搜索高亮是行内状态，
                // 它们一变就重建 modifier 链，`MessageBubble`（冷组合 17 scope）必然重跑。
                // 交互属性与这些视觉状态无关，用 remember 钉住身份；选中底色挪到下面的
                // 装饰层（drawBehind）里按绘制阶段读。
                val bubbleModifier = remember(
                    message.id,
                    selectionMode,
                    gestureEligible,
                    replyThresholdPx,
                    maxSwipePx,
                    groupPosition,
                ) {
                    val verticalPadding = bubbleVerticalPaddingFor(groupPosition)
                    Modifier
                        .pointerInput(message.id, selectionMode, gestureEligible) {
                            if (gestureEligible && !selectionMode) {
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
                        // Murexide：组内 0dp、跨组上下各 2dp（相邻两条合 4dp）。
                        .padding(
                            top = verticalPadding.top,
                            bottom = verticalPadding.bottom,
                        )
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
                            onClick = { if (selectionMode) onToggleSelection(message) },
                            onDoubleClick = if (gestureEligible && !selectionMode) {
                                { onQuickReaction(message) }
                            } else null,
                            onLongClick = {
                                if (selectionMode) onToggleSelection(message) else onLongPress(message)
                            }
                        )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 绘制阶段读：滑动位移 + 搜索高亮缩放（都不进组合）
                        .graphicsLayer {
                            translationX = displayedSwipeOffset.value
                            val scale = 1f + 0.015f * highlightProgress.value
                            scaleX = scale
                            scaleY = scale
                        }
                        .drawBehind {
                            // 行级装饰层：选中 / 搜索高亮的底色。旧写法是 background(color)，
                            // 颜色在组合期算出来，切一次选中态就要重建气泡 modifier 并重跑正文。
                            val highlightAlpha = if (selectedDecoration.value) 0.20f else 0.16f * highlightProgress.value
                            if (highlightAlpha > 0f) {
                                drawRoundRect(
                                    color = Primary.copy(alpha = highlightAlpha),
                                // 与旧 `background(…, DesignShapes.pill)` 的 18dp 圆角逐像素对齐
                                cornerRadius = CornerRadius(MaodouDesign.Radius.pill.toPx()),
                                )
                            }
                        }
                ) {
                MessageBubble(
                    message = message,
                    isOwnMessage = isOwn,
                    groupPosition = groupPosition,
                    showAvatar = showAvatar && !isOwn,
                    showSenderName = showSenderName && !isOwn,
                    isGroupEdge = isGroupEdge,
                    senderName = senderName,
                    memberRole = memberRole,
                    isGroupChat = isGroupChat,
                    mentionedUserIds = message.meta.mentions,
                    replyToPreview = replyToPreview,
                    onImageClick = onImageClick,
                    onVideoClick = onVideoClick,
                    onReply = null,
                    onReplyPreviewClick = onReplyPreviewClick,
                    onBoundsMeasured = onBoundsMeasured,
                    onFileClick = onFileClick,
                    voiceTranscript = message.meta.voiceTranscript,
                    isVoiceTranscribing = isVoiceTranscribing,
                    onRequestVoiceTranscript = onRequestVoiceTranscript,
                    onCopyVoiceTranscript = onCopyVoiceTranscript,
                    translationText = message.meta.displayedTranslation(),
                    isTranslating = isTranslating,
                    isAiAssisted = message.meta.aiAssisted,
                    currentUserId = currentUserId,
                    fileTransferProgress = fileTransferProgress,
                    fileTransferState = fileTransferState,
                    fileTransferError = fileTransferError,
                    onPauseFileTransfer = onPauseFileTransfer,
                    onResumeFileTransfer = onResumeFileTransfer,
                    onCancelFileTransfer = onCancelFileTransfer,
                    onRequestMediaAttachment = onRequestMediaAttachment,
                    mediaDownloadFailed = mediaDownloadFailed,
                    safetyWarning = safetyWarning,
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
                    showStatusIcon = true,
                    onStatusClick = { msg ->
                        if (msg.status == MessageStatus.FAILED) onLongPress(msg) else onStatusClick?.invoke(msg)
                    },
                    secretChatId = secretChatId,
                    modifier = bubbleModifier
                )
                }
                    if (waitingForDevice && isOwn) {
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
                    // 条件调用：rows that never render the footnote shouldn't pay its cold
                    // composition scope (第 10 轮 §12)。
                    if (shouldShowMessageActionRow(groupReadCount)) {
                        MessageActionRow(
                            message = message,
                            groupReadCount = groupReadCount,
                            onStatusClick = onStatusClick
                        )
                    }
                }
            }
        }
    }
}
