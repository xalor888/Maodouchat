package com.maodouchat.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.maodouchat.util.HapticGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 滑动释放策略：位移达行宽 45%，或松手速度达 3500 px/s。
 *
 * TG `ui/DialogsActivity.java:2682` 的 `getSwipeThreshold` 返回 `0.45f`，乘在整行宽度上；
 * `:2687` 的 `getSwipeEscapeVelocity` 返回 `3500`，`:2691` 不另设速度上限。
 */
internal object SwipeableChatItemReleasePolicy {
    const val THRESHOLD_RATIO = 0.45f
    const val ESCAPE_VELOCITY = 3500f

    fun shouldComplete(offsetRatio: Float, velocity: Float): Boolean =
        abs(offsetRatio) >= THRESHOLD_RATIO || abs(velocity) >= ESCAPE_VELOCITY
}

private const val SWIPE_THRESHOLD_RATIO = SwipeableChatItemReleasePolicy.THRESHOLD_RATIO
/**
 * 滑动逃逸速度：3500 px/s。
 *
 * TG `ui/DialogsActivity.java:2687` 的 `getSwipeEscapeVelocity` 返回 `3500`——松手瞬间的横向速度
 * 超过该值即判定为「甩动成功」，即使位移没过阈值也算触发。
 */
private const val SWIPE_ESCAPE_VELOCITY = SwipeableChatItemReleasePolicy.ESCAPE_VELOCITY

/**
 * Telegram-style swipeable chat row with Material 3 semantic colors:
 * - Swipe right -> Pin / Unpin + Read / Unread
 * - Swipe left  -> Mute / Archive / Delete (full left swipe triggers Delete)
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
    val openLeftRevealPx = actionWidthPx * 3f
    val fullDeleteThreshold = openLeftRevealPx * 0.92f
    // 行宽（px）：触发阈值以行宽为基准，与 TG 的 ItemTouchHelper 同一口径。
    var rowWidthPx by remember { mutableIntStateOf(0) }

    fun settleThresholdPx(): Float {
        val width = rowWidthPx
        return if (width > 0) width * SWIPE_THRESHOLD_RATIO else actionWidthPx * SWIPE_THRESHOLD_RATIO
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
    val latestOnOpenStateChange by rememberUpdatedState(onOpenStateChange)

    var settledOpen by remember { mutableStateOf(false) }
    var crossedSettleThreshold by remember { mutableStateOf(false) }
    var dragSnapJob by remember { mutableStateOf<Job?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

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
        Modifier.pointerInput(rightActionCount) {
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
                    val flung = abs(flingVelocity) >= SWIPE_ESCAPE_VELOCITY
                    when {
                        x <= -fullDeleteThreshold -> fireAndClose { latestOnDelete() }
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
        if (offset.value < 0f) {
            Row(
                modifier = Modifier.matchParentSize(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SwipeSemanticAction(
                    width = actionWidthDp,
                    icon = if (isMuted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                    label = stringResource(if (isMuted) R.string.swipe_unmute else R.string.swipe_mute),
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    progress = ((-offset.value) / actionWidthPx).coerceIn(0f, 1f),
                    onClick = { fireAndClose { latestOnMute() } }
                )
                SwipeSemanticAction(
                    width = actionWidthDp,
                    icon = if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                    label = stringResource(if (isArchived) R.string.swipe_unarchive else R.string.swipe_archive),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    progress = (((-offset.value) - actionWidthPx) / actionWidthPx).coerceIn(0f, 1f),
                    onClick = { fireAndClose { latestOnArchive() } }
                )
                SwipeSemanticAction(
                    width = actionWidthDp,
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.swipe_delete),
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                    progress = (((-offset.value) - actionWidthPx * 2f) / actionWidthPx).coerceIn(0f, 1f),
                    highlight = -offset.value >= fullDeleteThreshold,
                    onClick = { fireAndClose { latestOnDelete() } }
                )
            }
        }

        // Left-side actions (revealed on right swipe)
        if (offset.value > 0f) {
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
                    progress = (offset.value / actionWidthPx).coerceIn(0f, 1f),
                    onClick = { fireAndClose { latestOnPin() } }
                )
                if (latestOnToggleRead != null) {
                    SwipeSemanticAction(
                        width = actionWidthDp,
                        icon = if (isUnread) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread,
                        label = stringResource(if (isUnread) R.string.chat_mark_read else R.string.chat_mark_unread),
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                        progress = ((offset.value - actionWidthPx) / actionWidthPx).coerceIn(0f, 1f),
                        onClick = { fireAndClose { latestOnToggleRead?.invoke() } }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer { translationX = offset.value }
                .clickable(enabled = settledOpen && abs(offset.value) > 1f) { close() }
        ) {
            content()
        }
    }
}

@Composable
private fun SwipeSemanticAction(
    width: Dp,
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    progress: Float,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    val alpha = progress.coerceIn(0f, 1f)
    val scale = 0.78f + 0.22f * alpha
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            .background(if (highlight) containerColor.copy(alpha = 0.90f) else containerColor)
            .clickable(enabled = alpha > 0.3f, onClick = onClick)
            .padding(horizontal = 4.dp)
            .graphicsLayer {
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
            Spacer(modifier = Modifier.height(3.dp))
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
