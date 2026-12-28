package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maodouchat.R
import com.maodouchat.data.repository.ChannelStatisticsLoadResult
import com.maodouchat.data.repository.ChannelStatisticsRepository
import com.maodouchat.network.api.HttpChannelStatisticsApiClient
import com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChannelUsernamePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    val repository = remember {
        val api = HttpChannelStatisticsApiClient()
        ChannelStatisticsRepository(
            fetchRemoteStatistics = api::getStatistics,
        )
    }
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
