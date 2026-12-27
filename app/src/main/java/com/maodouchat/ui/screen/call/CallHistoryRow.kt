package com.maodouchat.ui.screen.call

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.call.CallRatingPolicy
import com.maodouchat.domain.calls.CallHistoryTime
import com.maodouchat.domain.calls.CallLogEntry
import com.maodouchat.domain.calls.CallRelativeTime
import com.maodouchat.ui.component.SearchHighlightSurface
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 通话记录的单行（第 11 轮从 `CallHistoryScreen` 的 `items` lambda 里抽出来）。
 *
 * 抽出来的目的只是让它能被渲染基线量到（单行冷组合 / 逐行滚动 20 行），
 * 结构与层级逐字保持原样：`Row` + 图标圆底 + 两行文字 + 回拨图标。
 */
@SuppressLint("LocalContextGetResourceValueCall")
@Composable
internal fun CallHistoryRow(
    entry: CallLogEntry,
    searchQuery: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    ratingStars: Int? = null,
) {
    val context = LocalContext.current
    val isMissed = entry.state == com.maodouchat.domain.calls.State.MISSED
    val isIncoming = entry.direction == com.maodouchat.domain.calls.Direction.INCOMING
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            // 长按单条弹出删除确认（点击仍回拨）
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(
                // TG `ui/Cells/ProfileSearchCell.java:751`：callCellStyle 下头像左缘 dp(14)、上缘 dp(6)；
                // 回拨位 `ui/CallLogActivity.java:458` 的右外边距 dp(8)。
                // 行高 56（`ui/Cells/ProfileSearchCell.java:396`）= 48dp 内容 + 上下各 4dp；
                // 44dp 头像在 48dp 内容里垂直居中，落到上缘 6dp，与 TG 一致。
                start = MaodouDesign.Spacing.rowGutter,
                top = MaodouDesign.Spacing.xs,
                end = MaodouDesign.Spacing.sm,
                bottom = MaodouDesign.Spacing.xs
            )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(MaodouDesign.Size.callHistoryTile)
                .testTag(CallHistoryRowAvatarTestTag)
                .background(
                    if (isMissed) MaterialTheme.colorScheme.error.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primaryContainer,
                    CircleShape
                )
        ) {
            Icon(
                imageVector = when {
                    isIncoming -> Icons.Filled.CallReceived
                    else -> Icons.Filled.CallMade
                },
                contentDescription = null,
                tint = if (isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact)
            )
        }
        // 头像右缘 14 + 44 = 58；TG 文本列起点 `nameLeft = dp(leftBaseline) = 72`
        // （`ui/Cells/ProfileSearchCell.java:458`、`messenger/AndroidUtilities.java:398`），间距 14dp。
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                // 搜索时高亮匹配对端名
                if (searchQuery.isBlank()) {
                    AnnotatedString(entry.peerName.ifBlank { entry.peerId })
                } else {
                    val (c, bg) = SearchHighlightSurface
                    com.maodouchat.ui.component.highlightedText(
                        entry.peerName.ifBlank { entry.peerId },
                        searchQuery,
                        c,
                        bg
                    )
                },
                style = CallHistoryTitleStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(CallHistoryRowTitleTestTag)
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.isVideo) {
                    Icon(
                        Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = LocalChatPalette.current.textSecondary,
                        modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon)
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                }
                Text(
                    text = buildString {
                        append(
                            when {
                                isMissed -> context.getString(R.string.missed_calls_badge)
                                isIncoming -> context.getString(R.string.call_history_incoming)
                                else -> context.getString(R.string.call_history_outgoing)
                            }
                        )
                        append(" · ")
                        append(callHistoryRelativeText(context, entry.startedAt))
                        if (entry.state == com.maodouchat.domain.calls.State.ANSWERED && entry.durationMs > 0L) {
                            append(" · ")
                            append(CallHistoryTime.formatDuration(entry.durationMs))
                        }
                    },
                    style = CallHistorySubtitleStyle,
                    color = if (isMissed) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (ratingStars != null && ratingStars in CallRatingPolicy.MIN_STARS..CallRatingPolicy.MAX_STARS) {
                    val starDescription = pluralStringResource(R.plurals.call_rating_star_cd, ratingStars, ratingStars)
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                    Text(
                        text = "·",
                        style = CallHistorySubtitleStyle,
                        color = LocalChatPalette.current.textSecondary,
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                contentDescription = starDescription
                            }
                            .testTag(CallHistoryRowRatingTestTag),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
                        )
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xxs))
                        Text(
                            text = ratingStars.toString(),
                            style = CallHistorySubtitleStyle,
                            color = LocalChatPalette.current.textSecondary,
                        )
                    }
                }
            }
        }
        // 回拨位 48dp 触摸目标 + 24dp 图标：TG `ui/CallLogActivity.java:458` 的 48×48 帧，
        // 图标本身是 `drawable/menu_call_create_2_24.xml` 的 24dp，靠 ImageView 的 CENTER 缩放居中。
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(MaodouDesign.Size.callHistoryCallback)
                .testTag(CallHistoryRowCallbackTestTag)
        ) {
            Icon(
                Icons.Filled.Call,
                contentDescription = stringResource(R.string.missed_calls_callback),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.callHistoryCallbackIcon)
            )
        }
    }
}

/** 文本列起点探针：几何测试用（`CallHistoryRowGeometryTest`）。 */
internal const val CallHistoryRowTitleTestTag = "callHistoryRowTitle"
/** 头像位探针：几何测试用。 */
internal const val CallHistoryRowAvatarTestTag = "callHistoryRowAvatar"
/** 回拨触摸位探针：几何测试用。 */
internal const val CallHistoryRowCallbackTestTag = "callHistoryRowCallback"
/** 通话评分探针：UI 测试用。 */
internal const val CallHistoryRowRatingTestTag = "callHistoryRowRating"

// 相对时间文案：分桶是 domain 纯决策，此处只做资源映射（从 CallHistoryScreen 随行搬来）。
private fun callHistoryRelativeText(context: android.content.Context, millis: Long): String =
    when (val bucket = CallHistoryTime.relativeTime(System.currentTimeMillis(), millis)) {
        CallRelativeTime.JustNow -> context.getString(R.string.time_just_now)
        is CallRelativeTime.MinutesAgo -> context.resources.getQuantityString(R.plurals.time_minutes_ago, bucket.minutes, bucket.minutes)
        is CallRelativeTime.HoursAgo -> context.resources.getQuantityString(R.plurals.time_hours_ago, bucket.hours, bucket.hours)
        is CallRelativeTime.DaysAgo -> context.resources.getQuantityString(R.plurals.time_days_ago, bucket.days, bucket.days)
        is CallRelativeTime.Date -> CallHistoryTime.formatDay(bucket.millis)
    }
