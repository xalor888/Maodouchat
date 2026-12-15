package com.maodouchat.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChatListLeftSwipeAction
import com.maodouchat.util.HapticGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 滑动释放策略：位移阈值按行宽 45%；松手速度达 3500 px/s 视为逃逸。
 *
 * TG `ui/DialogsActivity.java:2682` 的 `getSwipeThreshold` 返回 `0.45f`，乘在整行宽度上；
 * `:2687` 的 `getSwipeEscapeVelocity` 返回 `3500`，`:2691` 不另设速度上限。
 */
internal object SwipeableChatItemReleasePolicy {
    const val THRESHOLD_RATIO = 0.45f
    const val ESCAPE_VELOCITY = 3500f

    fun escapes(velocity: Float): Boolean = abs(velocity) >= ESCAPE_VELOCITY
}

/**
 * 滑动行的结构开关：只在越过 0 / 1px 阈值时翻转，用普通 state 承载，
 * 连续偏移量不进组合体。
 */
private data class SwipeChrome(
    val rightActionsVisible: Boolean,
    val leftActionsVisible: Boolean,
    val closeTapEnabled: Boolean,
)

/**
 * Telegram-style swipeable chat row with Material 3 semantic colors:
 * - Swipe right -> Pin / Unpin + Read / Unread
 * - Swipe left  -> Mute / Archive / Delete (full left swipe triggers Delete)
 * - [leftSwipeAction] 非 DEFAULT 时，左滑只露出该单个动作（TG 6 选 1 语义）
 */
@Composable
fun SwipeableChatItem(
    modifier: Modifier = Modifier,
    isPinned: Boolean = false,
    isMuted: Boolean = false,
    isArchived: Boolean = false,
    isUnread: Boolean = false,
    onPin: () -> Unit = {},
    onToggleRead: (() -> Unit)? = null,
    onMute: () -> Unit = {},
    onArchive: () -> Unit = {},
    onDelete: () -> Unit = {},
    onMoveToFolder: (() -> Unit)? = null,
    leftSwipeAction: ChatListLeftSwipeAction = ChatListLeftSwipeAction.DEFAULT,
    isOpened: Boolean = false,
    onOpenStateChange: ((Boolean) -> Unit)? = null,
    swipeEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val actionWidthDp = 76.dp
    val actionWidthPx = with(density) { actionWidthDp.toPx() }
    val rightActionCount = if (onToggleRead != null) 2 else 1
    val openRightRevealPx = actionWidthPx * rightActionCount
    val openLeftRevealPx = SwipeableChatItemLeftSwipePolicy.revealWidthPx(actionWidthPx, leftSwipeAction)
    val leftSingleAction = leftSwipeAction.isSingleAction
    // 单动作模式下只有「删除」保留整条滑到底直接执行，其余动作需要露出后点击。
    val fullDeleteThreshold = if (!leftSingleAction || leftSwipeAction == ChatListLeftSwipeAction.DELETE) {
        openLeftRevealPx * 0.92f
    } else {
        Float.NEGATIVE_INFINITY
    }
    // 行宽（px）：触发阈值以行宽为基准，与 TG 的 ItemTouchHelper 同一口径。
    var rowWidthPx by remember { mutableIntStateOf(0) }

    fun settleThresholdPx(): Float {
        return SwipeableChatItemLeftSwipePolicy.settleThresholdPx(
            rowWidthPx = rowWidthPx.toFloat(),
            actionWidthPx = actionWidthPx,
            action = leftSwipeAction,
        )
    }

    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val velocityTracker = remember { VelocityTracker() }
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val motion = LocalMotionSettings.current

    val latestOnPin by rememberUpdatedState(onPin)
    val latestOnToggleRead by rememberUpdatedState(onToggleRead)
    val latestOnMute by rememberUpdatedState(onMute)
    val latestOnArchive by rememberUpdatedState(onArchive)
    val latestOnDelete by rememberUpdatedState(onDelete)
    val latestOnMoveToFolder by rememberUpdatedState(onMoveToFolder)
    val latestOnOpenStateChange by rememberUpdatedState(onOpenStateChange)

    var settledOpen by remember { mutableStateOf(false) }
    var crossedSettleThreshold by remember { mutableStateOf(false) }
    var dragSnapJob by remember { mutableStateOf<Job?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    var chrome by remember { mutableStateOf(SwipeChrome(false, false, false)) }
    LaunchedEffect(Unit) {
        snapshotFlow {
            SwipeChrome(
                rightActionsVisible = offset.value < 0f,
                leftActionsVisible = offset.value > 0f,
                closeTapEnabled = settledOpen && abs(offset.value) > 1f,
            )
        }.distinctUntilChanged().collect { chrome = it }
    }

    fun close() {
        dragSnapJob?.cancel()
        settleJob?.cancel()
        latestOnOpenStateChange?.invoke(false)
        settleJob = scope.launch {
            offset.animateTo(0f, motion.springSpec(dampingRatio = 0.88f, stiffness = 440f))
            settledOpen = false
        }
    }

    fun settle(target: Float) {
        dragSnapJob?.cancel()
        settleJob?.cancel()
        latestOnOpenStateChange?.invoke(target != 0f)
        settleJob = scope.launch {
            offset.animateTo(target, motion.springSpec(dampingRatio = 0.86f, stiffness = 420f))
            settledOpen = target != 0f
        }
    }

    fun fireAndClose(action: () -> Unit) {
        HapticGate.perform(context, haptic, HapticFeedbackType.LongPress)
        action()
        close()
    }

    LaunchedEffect(swipeEnabled, isOpened) {
        if (!swipeEnabled || (!isOpened && (settledOpen || abs(offset.value) > 0.5f))) {
            dragSnapJob?.cancel()
            settleJob?.cancel()
            offset.animateTo(0f, motion.springSpec(dampingRatio = 0.88f, stiffness = 460f))
            settledOpen = false
        }
    }

    val swipeModifier = if (swipeEnabled) {
        Modifier.pointerInput(rightActionCount, leftSwipeAction) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragSnapJob?.cancel()
                    settleJob?.cancel()
                    velocityTracker.resetTracking()
                },
                onDragEnd = {
                    dragSnapJob?.cancel()
                    val x = offset.value
                    val threshold = settleThresholdPx()
                    val flingVelocity = velocityTracker.calculateVelocity().x
                    val flung = SwipeableChatItemReleasePolicy.escapes(flingVelocity)
                    when {
                        fullDeleteThreshold.isFinite() && x <= -fullDeleteThreshold ->
                            fireAndClose { latestOnDelete() }
                        x < -threshold -> settle(-openLeftRevealPx)
                        x > threshold -> settle(openRightRevealPx)
                        flung && x < 0f -> settle(-openLeftRevealPx)
                        flung && x > 0f -> settle(openRightRevealPx)
                        else -> close()
                    }
                    crossedSettleThreshold = false
                },
                onDragCancel = {
                    dragSnapJob?.cancel()
                    crossedSettleThreshold = false
                    close()
                }
            ) { change, dragAmount ->
                change.consume()
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                val next = (offset.value + dragAmount).coerceIn(
                    -openLeftRevealPx * 1.08f,
                    openRightRevealPx * 1.08f
                )
                dragSnapJob?.cancel()
                dragSnapJob = scope.launch { offset.snapTo(next) }
                val crossed = abs(next) >= settleThresholdPx()
                if (crossed && !crossedSettleThreshold) {
                    HapticGate.perform(context, haptic, HapticFeedbackType.TextHandleMove)
                    latestOnOpenStateChange?.invoke(true)
                }
                crossedSettleThreshold = crossed
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width }
            .then(swipeModifier)
    ) {
        // Right-side actions (revealed on left swipe)
        if (chrome.rightActionsVisible) {
            Row(
                modifier = Modifier.matchParentSize(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leftSingleAction) {
                    SingleLeftSwipeAction(
                        width = actionWidthDp,
                        action = leftSwipeAction,
                        isPinned = isPinned,
                        isMuted = isMuted,
                        isArchived = isArchived,
                        isUnread = isUnread,
                        progress = { ((-offset.value) / actionWidthPx).coerceIn(0f, 1f) },
                        highlight = { fullDeleteThreshold.isFinite() && -offset.value >= fullDeleteThreshold },
                        onClick = {
                            when (leftSwipeAction) {
                                ChatListLeftSwipeAction.PIN -> fireAndClose { latestOnPin() }
                                ChatListLeftSwipeAction.READ -> fireAndClose { latestOnToggleRead?.invoke() }
                                ChatListLeftSwipeAction.ARCHIVE -> fireAndClose { latestOnArchive() }
                                ChatListLeftSwipeAction.MUTE -> fireAndClose { latestOnMute() }
                                ChatListLeftSwipeAction.DELETE -> fireAndClose { latestOnDelete() }
                                ChatListLeftSwipeAction.FOLDER -> fireAndClose { latestOnMoveToFolder?.invoke() }
                                ChatListLeftSwipeAction.DEFAULT -> Unit
                            }
                        }
                    )
                } else {
                    SwipeSemanticAction(
                        width = actionWidthDp,
                        icon = if (isMuted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                        label = stringResource(if (isMuted) R.string.swipe_unmute else R.string.swipe_mute),
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                        progress = { ((-offset.value) / actionWidthPx).coerceIn(0f, 1f) },
                        onClick = { fireAndClose { latestOnMute() } }
                    )
                    SwipeSemanticAction(
                        width = actionWidthDp,
                        icon = if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                        label = stringResource(if (isArchived) R.string.swipe_unarchive else R.string.swipe_archive),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        progress = { (((-offset.value) - actionWidthPx) / actionWidthPx).coerceIn(0f, 1f) },
                        onClick = { fireAndClose { latestOnArchive() } }
                    )
                    SwipeSemanticAction(
                        width = actionWidthDp,
                        icon = Icons.Outlined.Delete,
                        label = stringResource(R.string.swipe_delete),
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        progress = { (((-offset.value) - actionWidthPx * 2f) / actionWidthPx).coerceIn(0f, 1f) },
                        highlight = { -offset.value >= fullDeleteThreshold },
                        onClick = { fireAndClose { latestOnDelete() } }
                    )
                }
            }
        }

        // Left-side actions (revealed on right swipe)
        if (chrome.leftActionsVisible) {
            Row(
                modifier = Modifier.matchParentSize(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SwipeSemanticAction(
                    width = actionWidthDp,
                    icon = Icons.Outlined.PushPin,
                    label = stringResource(if (isPinned) R.string.swipe_unpin else R.string.swipe_pin),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    progress = { (offset.value / actionWidthPx).coerceIn(0f, 1f) },
                    onClick = { fireAndClose { latestOnPin() } }
                )
                if (latestOnToggleRead != null) {
                    SwipeSemanticAction(
                        width = actionWidthDp,
                        icon = if (isUnread) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread,
                        label = stringResource(if (isUnread) R.string.chat_mark_read else R.string.chat_mark_unread),
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                        progress = { ((offset.value - actionWidthPx) / actionWidthPx).coerceIn(0f, 1f) },
                        onClick = { fireAndClose { latestOnToggleRead?.invoke() } }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer { translationX = offset.value }
                .clickable(enabled = chrome.closeTapEnabled) { close() }
        ) {
            content()
        }
    }
}

@Composable
internal fun SwipeSemanticAction(
    width: Dp,
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    progress: () -> Float,
    highlight: () -> Boolean = { false },
    onClick: () -> Unit
) {
    val latestProgress by rememberUpdatedState(progress)
    val latestHighlight by rememberUpdatedState(highlight)
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            .drawBehind {
                drawRect(
                    if (latestHighlight()) {
                        containerColor.copy(alpha = 0.90f)
                    } else {
                        containerColor
                    }
                )
            }
            .clickable(onClick = {
                if (latestProgress().coerceIn(0f, 1f) > 0.3f) onClick()
            })
            .padding(horizontal = MaodouDesign.Spacing.xs)
            .graphicsLayer {
                val alpha = latestProgress().coerceIn(0f, 1f)
                val scale = 0.78f + 0.22f * alpha
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(21.dp)
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.dense))
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
