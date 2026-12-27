package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import com.maodouchat.domain.groups.ChannelStatisticsSnapshot
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelStatsHeaderCard(
    channelName: String,
    username: String?,
    subscriberCount: Int,
    adminCount: Int,
    discussionBound: Boolean?,
    snapshot: ChannelStatisticsSnapshot,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                Icon(
                    Icons.Outlined.Campaign,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                )
                Text(
                    text = channelName.ifBlank { username?.let { "@$it" }.orEmpty() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                ChannelStatsBadge(
                    label = username?.takeIf(String::isNotBlank)?.let { "@$it" }
                        ?: stringResource(R.string.channel_stats_private_badge),
                )
                if (discussionBound != null) {
                    ChannelStatsBadge(
                        label = stringResource(
                            if (discussionBound) R.string.channel_stats_discussion_linked
                            else R.string.channel_stats_discussion_none,
                        ),
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.channel_stats_roles_summary,
                    ChannelStatisticsPolicy.formatCompactCount(subscriberCount.toLong()),
                    ChannelStatisticsPolicy.formatCompactCount(adminCount.toLong()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            if (snapshot.sampleTruncated) {
                Text(
                    text = pluralStringResource(
                        R.plurals.channel_stats_sample_truncated_hint,
                        snapshot.sampledMessages,
                        snapshot.sampledMessages,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textHint,
                )
            }
        }
    }
}

@Composable
private fun ChannelStatsBadge(label: String) {
    Surface(
        shape = MaodouDesign.DesignShapes.chip,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs),
        )
    }
}

@Composable
internal fun ChannelStatsBanner(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.control,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
            modifier = Modifier.padding(MaodouDesign.Spacing.md),
        )
    }
}

@Composable
internal fun ChannelStatsMetricsGrid(snapshot: ChannelStatisticsSnapshot) {
    val unavailable = stringResource(R.string.channel_stats_metric_unavailable)
    val trendText = when (val trend = snapshot.postTrendPercent) {
        null -> stringResource(R.string.channel_stats_metric_trend_na)
        0 -> stringResource(R.string.channel_stats_metric_trend_flat)
        else -> if (trend > 0) {
            stringResource(R.string.channel_stats_metric_trend_up, trend)
        } else {
            stringResource(R.string.channel_stats_metric_trend_down, trend)
        }
    }
    val avgViewsValue = snapshot.averageViewsPerPost?.let(ChannelStatisticsPolicy::formatCompactCount) ?: unavailable
    val avgViewsSub = if (snapshot.hasViews) {
        stringResource(
            R.string.channel_stats_metric_total_views,
            ChannelStatisticsPolicy.formatCompactCount(snapshot.totalViews),
        )
    } else {
        unavailable
    }
    val reachValue = snapshot.reachPercent?.let(::formatPercent) ?: unavailable
    val totalInteractions = (snapshot.totalReactions + snapshot.totalReplies).toLong()
    val engagementRate = snapshot.engagementRatePercent
    val interactionSub = if (engagementRate != null) {
        stringResource(
            R.string.channel_stats_metric_interactions_sub,
            formatPercent(engagementRate),
        )
    } else {
        stringResource(
            R.string.channel_stats_metric_reactions_replies,
            ChannelStatisticsPolicy.formatCompactCount(snapshot.totalReactions.toLong()),
            ChannelStatisticsPolicy.formatCompactCount(snapshot.totalReplies.toLong()),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            ChannelStatsMetricTile(
                title = stringResource(R.string.channel_stats_metric_posts_7d),
                value = ChannelStatisticsPolicy.formatCompactCount(snapshot.postsLast7Days.toLong()),
                subtitle = stringResource(
                    R.string.channel_stats_metric_posts_sub,
                    ChannelStatisticsPolicy.formatCompactCount(snapshot.totalPosts.toLong()),
                    String.format(Locale.US, "%.1f", snapshot.averagePostsPerDay7d),
                ),
                footnote = trendText,
                modifier = Modifier.weight(1f),
            )
            ChannelStatsMetricTile(
                title = stringResource(R.string.channel_stats_metric_avg_views),
                value = avgViewsValue,
                subtitle = avgViewsSub,
                footnote = if (snapshot.viewCandidatePosts > 0) {
                    "${snapshot.fetchedViewCountPosts}/${snapshot.viewCandidatePosts}"
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            ChannelStatsMetricTile(
                title = stringResource(R.string.channel_stats_metric_reach),
                value = reachValue,
                subtitle = stringResource(R.string.channel_stats_metric_reach_sub),
                footnote = null,
                modifier = Modifier.weight(1f),
            )
            ChannelStatsMetricTile(
                title = stringResource(R.string.channel_stats_metric_interactions),
                value = ChannelStatisticsPolicy.formatCompactCount(totalInteractions),
                subtitle = interactionSub,
                footnote = if (snapshot.engagementRatePercent != null) {
                    stringResource(
                        R.string.channel_stats_metric_reactions_replies,
                        ChannelStatisticsPolicy.formatCompactCount(snapshot.totalReactions.toLong()),
                        ChannelStatisticsPolicy.formatCompactCount(snapshot.totalReplies.toLong()),
                    )
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ChannelStatsMetricTile(
    title: String,
    value: String,
    subtitle: String,
    footnote: String?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = LocalChatPalette.current.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = LocalChatPalette.current.textHint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!footnote.isNullOrBlank()) {
                Text(
                    text = footnote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatPercent(value: Double): String =
    String.format(Locale.US, "%.1f%%", value.coerceAtLeast(0.0))
