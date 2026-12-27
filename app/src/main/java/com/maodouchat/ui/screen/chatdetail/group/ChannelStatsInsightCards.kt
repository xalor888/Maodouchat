package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.groups.ChannelCategoryBreakdown
import com.maodouchat.domain.groups.ChannelDailyActivityPoint
import com.maodouchat.domain.groups.ChannelPostCategory
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import com.maodouchat.domain.groups.ChannelStatisticsSnapshot
import com.maodouchat.domain.groups.ChannelTopPostStat
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val postDateFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

@Composable
internal fun ChannelStatsActivityCard(points: List<ChannelDailyActivityPoint>) {
    val peak = points.maxOfOrNull { it.postCount } ?: 0
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.channel_stats_activity_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(
                        R.string.channel_stats_activity_peak,
                        ChannelStatisticsPolicy.formatCompactCount(peak.toLong()),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textHint,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MaodouDesign.Size.channelStatsChartHeight),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                verticalAlignment = Alignment.Bottom,
            ) {
                points.forEach { point ->
                    val barCd = pluralStringResource(
                        R.plurals.channel_stats_activity_bar_cd,
                        point.postCount,
                        point.label,
                        point.postCount,
                    )
                    val fraction = if (peak > 0 && point.postCount > 0) {
                        (point.postCount.toFloat() / peak.toFloat()).coerceIn(0.12f, 1f)
                    } else {
                        0.06f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics { contentDescription = barCd },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(fraction)
                                .clip(RoundedCornerShape(topStart = MaodouDesign.Radius.xs, topEnd = MaodouDesign.Radius.xs))
                                .background(
                                    if (point.postCount > 0) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                ),
                        )
                    }
                }
            }
            if (points.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        points.first().label,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint,
                    )
                    Text(
                        points[points.size / 2].label,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint,
                    )
                    Text(
                        points.last().label,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChannelStatsBreakdownCard(
    breakdown: List<ChannelCategoryBreakdown>,
    editedPosts: Int,
    starredPosts: Int,
    forwardedPosts: Int,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.channel_stats_breakdown_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            breakdown.forEach { entry ->
                val fraction = (entry.sharePercent.toFloat() / 100f).coerceIn(0.03f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(categoryLabelRes(entry.category)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${ChannelStatisticsPolicy.formatCompactCount(entry.count.toLong())} (${entry.sharePercent}%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalChatPalette.current.textSecondary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(MaodouDesign.Spacing.tight)
                            .clip(MaodouDesign.DesignShapes.capsule)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .clip(MaodouDesign.DesignShapes.capsule)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(top = MaodouDesign.Spacing.xs))
            Text(
                text = stringResource(
                    R.string.channel_stats_meta_summary,
                    ChannelStatisticsPolicy.formatCompactCount(editedPosts.toLong()),
                    ChannelStatisticsPolicy.formatCompactCount(starredPosts.toLong()),
                    ChannelStatisticsPolicy.formatCompactCount(forwardedPosts.toLong()),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textHint,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelStatsReactionsCard(snapshot: ChannelStatisticsSnapshot) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.channel_stats_top_reactions_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                snapshot.topEmojis.forEach { reaction ->
                    Surface(
                        shape = MaodouDesign.DesignShapes.pill,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "${reaction.emoji} ${ChannelStatisticsPolicy.formatCompactCount(reaction.count.toLong())}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.xs,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChannelStatsTopPostsCard(
    topPosts: List<ChannelTopPostStat>,
    onOpenMessage: (String) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.channel_stats_top_posts_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(
                    start = MaodouDesign.Spacing.lg,
                    end = MaodouDesign.Spacing.lg,
                    top = MaodouDesign.Spacing.lg,
                    bottom = MaodouDesign.Spacing.sm,
                ),
            )
            topPosts.forEachIndexed { index, post ->
                val preview = post.preview.ifBlank { stringResource(postFallbackLabelRes(post.type)) }
                val dateLabel = remember(post.timestamp) {
                    Instant.ofEpochMilli(post.timestamp).atZone(ZoneId.systemDefault()).format(postDateFormatter)
                }
                val postViewCount = post.viewCount
                val metricsText = if (postViewCount != null) {
                    stringResource(
                        R.string.channel_stats_post_metrics_with_views,
                        ChannelStatisticsPolicy.formatCompactCount(postViewCount),
                        ChannelStatisticsPolicy.formatCompactCount(post.reactionCount.toLong()),
                        ChannelStatisticsPolicy.formatCompactCount(post.replyCount.toLong()),
                    )
                } else {
                    stringResource(
                        R.string.channel_stats_post_metrics_no_views,
                        ChannelStatisticsPolicy.formatCompactCount(post.reactionCount.toLong()),
                        ChannelStatisticsPolicy.formatCompactCount(post.replyCount.toLong()),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenMessage(post.messageId) }
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalChatPalette.current.textHint,
                        )
                    }
                    Text(
                        text = metricsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
                if (index < topPosts.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg))
                }
            }
        }
    }
}

private fun categoryLabelRes(category: ChannelPostCategory): Int = when (category) {
    ChannelPostCategory.TEXT -> R.string.channel_stats_category_text
    ChannelPostCategory.MEDIA -> R.string.channel_stats_category_media
    ChannelPostCategory.VOICE -> R.string.channel_stats_category_voice
    ChannelPostCategory.FILE -> R.string.channel_stats_category_file
    ChannelPostCategory.LOCATION -> R.string.channel_stats_category_location
    ChannelPostCategory.OTHER -> R.string.channel_stats_category_other
}

private fun postFallbackLabelRes(type: MessageType): Int = when (type) {
    MessageType.IMAGE, MessageType.GIF, MessageType.VIDEO, MessageType.STICKER -> R.string.channel_stats_post_type_media
    MessageType.VOICE -> R.string.channel_stats_post_type_voice
    MessageType.FILE -> R.string.channel_stats_post_type_file
    MessageType.LOCATION -> R.string.channel_stats_post_type_location
    else -> R.string.channel_stats_post_type_other
}
