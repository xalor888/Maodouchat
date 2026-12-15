package com.maodouchat.ui.component

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MarkChatRead
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.maodouchat.R
import com.maodouchat.util.ChatListLeftSwipeAction

/**
 * 左滑露出的动作条几何。
 *
 * 默认模式沿用三动作条（3 × 动作块宽，76dp 仅作宽度来源，不是新尺寸）；
 * 单动作模式（[ChatListLeftSwipeAction.isSingleAction]）只露 1 块。
 *
 * TG 的 `getSwipeThreshold` 是整行 45%（`ui/DialogsActivity.java:2682`），但那套是
 * 「过阈值即执行」；MD 是「露出后点击」，单动作块只有 76dp，若仍按整行 45% 会出现
 * 阈值大于露出宽度、永远打不开的情况。因此单动作模式的阈值取
 * `min(整行 45%, 动作块 50%)`，默认模式不变。
 */
internal object SwipeableChatItemLeftSwipePolicy {
    const val DEFAULT_ACTION_COUNT = 3
    const val SINGLE_ACTION_COUNT = 1
    const val SINGLE_REVEAL_RATIO = 0.5f

    fun revealWidthPx(actionWidthPx: Float, action: ChatListLeftSwipeAction): Float =
        actionWidthPx * if (action.isSingleAction) SINGLE_ACTION_COUNT else DEFAULT_ACTION_COUNT

    fun settleThresholdPx(
        rowWidthPx: Float,
        actionWidthPx: Float,
        action: ChatListLeftSwipeAction
    ): Float {
        val rowThreshold = if (rowWidthPx > 0f) {
            rowWidthPx * SwipeableChatItemReleasePolicy.THRESHOLD_RATIO
        } else {
            actionWidthPx * SwipeableChatItemReleasePolicy.THRESHOLD_RATIO
        }
        return if (action.isSingleAction) {
            minOf(rowThreshold, actionWidthPx * SINGLE_REVEAL_RATIO)
        } else {
            rowThreshold
        }
    }
}

/**
 * 左滑单动作块：图标/文案/配色随 [action] 变化，语义与默认三动作条中的同名动作一致。
 */
@Composable
internal fun SingleLeftSwipeAction(
    width: Dp,
    action: ChatListLeftSwipeAction,
    isPinned: Boolean,
    isMuted: Boolean,
    isArchived: Boolean,
    isUnread: Boolean,
    progress: () -> Float,
    highlight: () -> Boolean,
    onClick: () -> Unit
) {
    val icon = when (action) {
        ChatListLeftSwipeAction.PIN -> Icons.Outlined.PushPin
        ChatListLeftSwipeAction.READ -> if (isUnread) Icons.Outlined.MarkChatRead else Icons.Outlined.MarkChatUnread
        ChatListLeftSwipeAction.ARCHIVE -> if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive
        ChatListLeftSwipeAction.MUTE -> if (isMuted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff
        ChatListLeftSwipeAction.DELETE -> Icons.Outlined.Delete
        ChatListLeftSwipeAction.FOLDER, ChatListLeftSwipeAction.DEFAULT -> Icons.Outlined.Folder
    }
    val label = when (action) {
        ChatListLeftSwipeAction.PIN -> stringResource(if (isPinned) R.string.swipe_unpin else R.string.swipe_pin)
        ChatListLeftSwipeAction.READ -> stringResource(if (isUnread) R.string.chat_mark_read else R.string.chat_mark_unread)
        ChatListLeftSwipeAction.ARCHIVE -> stringResource(if (isArchived) R.string.swipe_unarchive else R.string.swipe_archive)
        ChatListLeftSwipeAction.MUTE -> stringResource(if (isMuted) R.string.swipe_unmute else R.string.swipe_mute)
        ChatListLeftSwipeAction.DELETE -> stringResource(R.string.swipe_delete)
        ChatListLeftSwipeAction.FOLDER, ChatListLeftSwipeAction.DEFAULT -> stringResource(R.string.swipe_folders)
    }
    val containerColor = when (action) {
        ChatListLeftSwipeAction.DELETE -> MaterialTheme.colorScheme.error
        ChatListLeftSwipeAction.MUTE -> MaterialTheme.colorScheme.secondary
        ChatListLeftSwipeAction.READ -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val contentColor = when (action) {
        ChatListLeftSwipeAction.DELETE -> MaterialTheme.colorScheme.onError
        ChatListLeftSwipeAction.MUTE -> MaterialTheme.colorScheme.onSecondary
        ChatListLeftSwipeAction.READ -> MaterialTheme.colorScheme.onTertiary
        else -> MaterialTheme.colorScheme.onPrimary
    }
    SwipeSemanticAction(
        width = width,
        icon = icon,
        label = label,
        containerColor = containerColor,
        contentColor = contentColor,
        progress = progress,
        highlight = highlight,
        onClick = onClick,
    )
}
