package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.ChannelStatisticsLoadResult
import com.maodouchat.data.repository.ChannelStatisticsRepository
import com.maodouchat.domain.groups.ChannelCategoryBreakdown
import com.maodouchat.domain.groups.ChannelDailyActivityPoint
import com.maodouchat.domain.groups.ChannelPostCategory
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import com.maodouchat.domain.groups.ChannelStatisticsSnapshot
import com.maodouchat.domain.groups.ChannelTopPostStat
import com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChannelUsernamePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val postDateFormatter = DateTimeFormatter.ofPattern("MM/dd", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelStatsScreen(
    chatId: String,
    viewModel: GroupDetailViewModel,
    onBack: () -> Unit,
    onOpenMessage: (String) -> Unit = {},
) {
    val groupState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val repository = remember { ChannelStatisticsRepository() }
    val savedUsername = remember(chatId) { ChannelUsernamePreferences.getUsername(context, chatId) }
    val subscriberCount = groupState.members.size
    val adminCount = remember(groupState.members) {
        groupState.members.count { it.role == "OWNER" || it.role == "ADMIN" }
    }

    var refreshKey by remember(chatId) { mutableIntStateOf(0) }
    var loadingStats by remember(chatId) { mutableStateOf(true) }
    var loadResult by remember(chatId) { mutableStateOf<ChannelStatisticsLoadResult?>(null) }
    var loadFailed by remember(chatId) { mutableStateOf(false) }

    LaunchedEffect(chatId, subscriberCount, groupState.isChannel, groupState.isLoading, refreshKey) {
        if (groupState.isLoading) return@LaunchedEffect
        if (!groupState.isChannel) {
            loadingStats = false
            loadResult = null
            loadFailed = false
            return@LaunchedEffect
        }
        loadingStats = true
        loadFailed = false
        try {
            val result = withContext(Dispatchers.IO) {
                repository.load(chatId = chatId, subscriberCount = subscriberCount)
            }
            result.fold(
                onSuccess = { loaded -> loadResult = loaded },
                onFailure = { loadFailed = true },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        } finally {
            loadingStats = false
        }
    }

    Scaffold(
        containerColor = LocalChatPalette.current.chatBackground,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.channel_stats_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                actions = {
                    if (groupState.isChannel) {
                        IconButton(
                            onClick = { if (!loadingStats) refreshKey++ },
                            enabled = !loadingStats && !groupState.isLoading,
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.channel_stats_refresh),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        ChannelStatsContent(
            channelName = groupState.groupName,
            username = savedUsername,
            subscriberCount = subscriberCount,
            adminCount = adminCount,
            isChannel = groupState.isChannel,
            isLoading = groupState.isLoading || loadingStats,
            loadFailed = loadFailed,
            loadResult = loadResult,
            onRetry = { if (!loadingStats) refreshKey++ },
            onOpenMessage = onOpenMessage,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        )
    }
}

@Composable
internal fun ChannelStatsContent(
    channelName: String,
    username: String?,
    subscriberCount: Int,
    adminCount: Int,
    isChannel: Boolean,
    isLoading: Boolean,
    loadFailed: Boolean,
    loadResult: ChannelStatisticsLoadResult?,
    onRetry: () -> Unit,
    onOpenMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        isLoading -> {
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        !isChannel -> {
            ChannelStatsMessageState(
                text = stringResource(R.string.channel_stats_not_channel),
                modifier = modifier,
            )
        }
        loadFailed || loadResult == null -> {
            ChannelStatsMessageState(
                text = stringResource(R.string.channel_stats_load_failed),
                actionLabel = stringResource(R.string.channel_stats_retry),
                onAction = onRetry,
                modifier = modifier,
            )
        }
        else -> {
            val snapshot = loadResult.snapshot
            LazyColumn(
                modifier = modifier.padding(horizontal = MaodouDesign.Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
            ) {
                item(key = "header") {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    ChannelStatsHeaderCard(
                        channelName = channelName,
                        username = username,
                        subscriberCount = subscriberCount,
                        adminCount = adminCount,
                        discussionBound = loadResult.discussionBound,
                        snapshot = snapshot,
                    )
                }

                if (!snapshot.hasPosts) {
                    item(key = "empty") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaodouDesign.DesignShapes.card,
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(MaodouDesign.Spacing.xl),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                            ) {
                                Icon(
                                    Icons.Outlined.BarChart,
                                    contentDescription = null,
                                    modifier = Modifier.size(MaodouDesign.Size.emptyIcon),
                                    tint = LocalChatPalette.current.textHint,
                                )
                                Text(
                                    stringResource(R.string.channel_stats_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    stringResource(R.string.channel_stats_empty_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalChatPalette.current.textSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                } else {
                    if (snapshot.viewCandidatePosts > 0 && !snapshot.hasViews) {
                        item(key = "views_banner") {
                            ChannelStatsBanner(stringResource(R.string.channel_stats_views_unavailable))
                        }
                    } else if (loadResult.viewsLoadFailedCount > 0 && snapshot.hasViews) {
                        item(key = "views_partial_banner") {
                            ChannelStatsBanner(
                                stringResource(
                                    R.string.channel_stats_views_partial,
                                    snapshot.fetchedViewCountPosts,
                                    snapshot.viewCandidatePosts,
                                ),
                            )
                        }
                    }

                    item(key = "metrics_grid") {
                        ChannelStatsMetricsGrid(snapshot = snapshot)
                    }

                    item(key = "activity_chart") {
                        ChannelStatsActivityCard(points = snapshot.dailyActivity14d)
                    }

                    if (snapshot.categoryBreakdown.isNotEmpty()) {
                        item(key = "breakdown") {
                            ChannelStatsBreakdownCard(
                                breakdown = snapshot.categoryBreakdown,
                                editedPosts = snapshot.editedPosts,
                                starredPosts = snapshot.starredPosts,
                                forwardedPosts = snapshot.forwardedPosts,
                            )
                        }
                    }

                    if (snapshot.topEmojis.isNotEmpty()) {
                        item(key = "top_emojis") {
                            ChannelStatsReactionsCard(snapshot = snapshot)
                        }
                    }

                    if (snapshot.topPosts.isNotEmpty()) {
                        item(key = "top_posts") {
                            ChannelStatsTopPostsCard(
                                topPosts = snapshot.topPosts,
                                onOpenMessage = onOpenMessage,
                            )
                        }
                    }
                }

                item(key = "footer") {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xl))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelStatsHeaderCard(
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
private fun ChannelStatsBanner(text: String) {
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
private fun ChannelStatsMetricsGrid(snapshot: ChannelStatisticsSnapshot) {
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

@Composable
private fun ChannelStatsActivityCard(points: List<ChannelDailyActivityPoint>) {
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
private fun ChannelStatsBreakdownCard(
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
private fun ChannelStatsReactionsCard(snapshot: ChannelStatisticsSnapshot) {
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
private fun ChannelStatsTopPostsCard(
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

@Composable
private fun ChannelStatsMessageState(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
            modifier = Modifier.padding(MaodouDesign.Spacing.xl),
        ) {
            Icon(
                Icons.Outlined.BarChart,
                contentDescription = null,
                modifier = Modifier.size(MaodouDesign.Size.emptyIcon),
                tint = LocalChatPalette.current.textHint,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, color = MaterialTheme.colorScheme.primary)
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

private fun formatPercent(value: Double): String =
    String.format(Locale.US, "%.1f%%", value.coerceAtLeast(0.0))
