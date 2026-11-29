package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import com.maodouchat.R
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
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(
            stringResource(R.string.chat_archived_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                archivedCount.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 78.dp),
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
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = onBadgeClick)
                .semantics { contentDescription = markReadDesc }
        } else Modifier,
        contentAlignment = Alignment.CenterEnd
    ) {
        Badge(
            containerColor = if (notificationsMuted) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary,
            contentColor = if (notificationsMuted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary
        ) {
            if (unreadLabel.isNotBlank()) Text(unreadLabel, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun rememberFormattedChatTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val configuration = LocalConfiguration.current
    val locale = ConfigurationCompat.getLocales(configuration)[0] ?: Locale.getDefault()
    val yesterdayLabel = stringResource(R.string.chat_yesterday)
    return formatChatListTime(
        ts = timestampMs,
        nowMs = System.currentTimeMillis(),
        locale = locale,
        yesterdayLabel = yesterdayLabel
    )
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
    yesterdayLabel: String = "昨天"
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
