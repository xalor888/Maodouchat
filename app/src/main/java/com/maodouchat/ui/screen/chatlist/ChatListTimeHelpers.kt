package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
internal fun ChatListArchiveShortcutRow(
    archivedCount: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MaodouDesign.Size.topBarCollapsedHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(MaodouDesign.Radius.md),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(MaodouDesign.Size.controlTile)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                )
            }
        }
        Spacer(Modifier.width(MaodouDesign.Spacing.rowGutter))
        Text(
            stringResource(R.string.chat_archived_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Surface(
            shape = MaodouDesign.DesignShapes.control,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                archivedCount.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xxs)
            )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    )
}

@Composable
internal fun ChatListUnreadBadge(
    unreadLabel: String,
    notificationsMuted: Boolean,
    markReadDesc: String,
    onBadgeClick: (() -> Unit)?
) {
    Box(
        modifier = if (onBadgeClick != null) {
            Modifier
                .sizeIn(minWidth = MaodouDesign.Size.minTouchTarget, minHeight = MaodouDesign.Size.minTouchTarget)
                .clickable(role = Role.Button, onClick = onBadgeClick)
                .semantics { contentDescription = markReadDesc }
        } else Modifier,
        contentAlignment = Alignment.CenterEnd
    ) {
        if (notificationsMuted) {
            // 静音会话降级为 10dp 灰点：不显示具体未读数（Telegram 口径）。
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.indicatorDot)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
                    .testTag(ChatListMutedDotTestTag),
            )
        } else {
            // 表 1 A 组要求显式全圆角胶囊；M3 Badge 默认 CornerFull，这里再用
            // RoundedCornerShape(percent = 50) 夹一层，语义固定为
            // `canvas.drawRoundRect(rect, rect.height()/2f, rect.height()/2f, paint)`
            // （ui/Cells/DialogCell.java:4574）。
            Badge(
                modifier = Modifier.clip(MaodouDesign.DesignShapes.full),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                if (unreadLabel.isNotBlank()) Text(unreadLabel, style = ChatListBadgeStyle)
            }
        }
    }
}

internal const val ChatListMutedDotTestTag = "chatListMutedDot"

/**
 * 会话行的时间戳文本。
 *
 * 名字里的 `remember` 以前名不副实：它每次重组都新建 2~4 个 `Calendar` 和 1 个
 * `SimpleDateFormat`（后者内部还要建 `DecimalFormat`/`DigitList`），而滚动时每个可见行
 * 都会重组。现在按「时间戳 + 语言 + 昨天标签」缓存；只要这三者不变就复用上一次的字符串。
 *
 * 缓存键不含「当前时间」，所以跨零点不会自己刷新——这与改前行为一致（改前也是每次重组
 * 用 `System.currentTimeMillis()` 现算，滚动中同样不会触发整表重算），但行内不会因为
 * 无关重组反复做日历/格式化分配。
 */
@Composable
internal fun rememberFormattedChatTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    val yesterdayLabel = stringResource(R.string.chat_yesterday)
    return remember(timestampMs, locale, yesterdayLabel) {
        formatChatListTime(
            ts = timestampMs,
            nowMs = System.currentTimeMillis(),
            locale = locale,
            yesterdayLabel = yesterdayLabel
        )
    }
}

/**
 * Locale-aware Telegram-style timestamp formatter:
 * - Same day / slight future clock skew (<= 5 min): HH:mm
 * - Yesterday: localized "Yesterday"
 * - Within 6 days: localized weekday short name
 * - Same year: MM/dd
 * - Previous years: yy/MM/dd
 */
internal fun formatChatListTime(
    ts: Long,
    nowMs: Long = System.currentTimeMillis(),
    locale: Locale = Locale.getDefault(),
    yesterdayLabel: String
): String {
    if (ts <= 0L) return ""
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val msgCal = Calendar.getInstance().apply { timeInMillis = ts }

    // Future skew up to 5 minutes still renders as time-of-day
    if (ts > nowMs && ts - nowMs <= 5 * 60_000L) {
        return SimpleDateFormat("HH:mm", locale).format(Date(ts))
    }

    val sameYear = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR)
    if (sameYear && nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)) {
        return SimpleDateFormat("HH:mm", locale).format(Date(ts))
    }

    val msgMidnight = Calendar.getInstance().apply {
        timeInMillis = ts
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val nowMidnight = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val dayDiff = ((nowMidnight.timeInMillis - msgMidnight.timeInMillis) / 86_400_000L).toInt()
    return when {
        dayDiff == 1 -> yesterdayLabel
        dayDiff in 2..6 -> SimpleDateFormat("EEE", locale).format(Date(ts))
        sameYear -> SimpleDateFormat("MM/dd", locale).format(Date(ts))
        else -> SimpleDateFormat("yy/MM/dd", locale).format(Date(ts))
    }
}
