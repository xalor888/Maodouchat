package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreFeedFilterPolicy
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.PullToRefreshLayout
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.component.SearchHighlightAccent
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.LikeAccent
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 「朋友圈」子页（G116 从 `ExploreSubScreens.kt` 拆出，原 209 行）。
 *
 * 与 `ExploreScreen` 的动态流一致，但默认过滤 PUBLIC + 只显示「近 30 天」，支持下拉刷新。
 * 含 `relativeTime`（时间本地化）与 `highlightedText`（搜索关键词高亮）——
 * 两者在 `ExplorePostDetailScreen.kt` 与 `ExploreScreen.kt` 各有一份同名的 private 副本，
 * 这是本代码库的既有模式（跨文件重复的小助手），搬移时保持一致。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`。
 * 纯搬移，不改判断。
 */

/**
 * 「朋友圈」子页：与 ExploreScreen 的动态流一致，但默认过滤 PUBLIC + 只显示"近 30 天"
 *  - 支持下拉刷新
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MomentsScreen(
    onBack: () -> Unit = {},
    onOpenAuthor: (String) -> Unit = {},
    onOpenPost: (String) -> Unit = {},
    viewModel: ExploreViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.explore_moments), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconWide))
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh) { Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.common_refresh), tint = MaterialTheme.colorScheme.primary) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        var momentsSearch by rememberSaveable { mutableStateOf("") }
        // 1.330：只看带图片的动态（与 Explore 动态流 1.192 一致）
        var momentsOnlyMedia by rememberSaveable { mutableStateOf(false) }
        val publicPosts = remember(state.posts) { ExploreFeedFilterPolicy.publicRecent(state.posts, System.currentTimeMillis()) }
        val filteredMoments = remember(state.posts, momentsSearch, momentsOnlyMedia) {
            ExploreFeedFilterPolicy.filterMoments(state.posts, System.currentTimeMillis(), momentsOnlyMedia, momentsSearch)
        }
        // 8.59：朋友圈接分页——滚动到底触发 loadMore（与 ExploreScreen 一致）；
        // 搜索激活或已到底暂停，避免过滤视图不增长时持续拉取
        val momentsListState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(momentsListState) {
            androidx.compose.runtime.snapshotFlow {
                val layoutInfo = momentsListState.layoutInfo
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= layoutInfo.totalItemsCount - 3 && layoutInfo.totalItemsCount > 0
            }.distinctUntilChanged().collect { shouldLoadMore ->
                if (shouldLoadMore && momentsSearch.isBlank() && state.hasMore) viewModel.loadMore()
            }
        }
        if (publicPosts.isEmpty() && state.isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                MaodouProgressRing(size = MaodouDesign.Size.controlTile, strokeWidth = MaodouDesign.Spacing.xs, sweep = 360f)
            }
            return@Scaffold
        }
        if (publicPosts.isEmpty()) {
            val loadError = state.feedErrorMessage ?: state.errorMessage
            if (!loadError.isNullOrBlank()) {
                MaodouEmptyState(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    title = stringResource(R.string.explore_posts_load_failed),
                    message = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        loadError,
                        stringResource(R.string.explore_posts_load_failed)
                    ),
                    icon = { ExploreEmptyStateIcon(EmptyStateType.NETWORK_ERROR) },
                    action = {
                        MaodouButton(onClick = { viewModel.refresh() }, style = MaodouButtonStyle.Tonal) {
                            Text(stringResource(R.string.empty_state_retry))
                        }
                    }
                )
            } else {
                MaodouEmptyState(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    title = stringResource(R.string.explore_moments_empty),
                    icon = { ExploreEmptyStateIcon(EmptyStateType.MOMENTS) },
                    action = {
                        MaodouButton(onClick = { viewModel.refresh() }, style = MaodouButtonStyle.Tonal) {
                            Text(stringResource(R.string.common_refresh))
                        }
                    }
                )
            }
            return@Scaffold
        }
        PullToRefreshLayout(
            isRefreshing = state.isLoading,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
        ) {
            LazyColumn(
                state = momentsListState,
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding(),
                contentPadding = PaddingValues(MaodouDesign.Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)
            ) {
                item(key = "moments_filters", contentType = "filters") {
                    MaodouChip(
                        label = stringResource(R.string.explore_feed_only_media),
                        selected = momentsOnlyMedia,
                        onClick = { momentsOnlyMedia = !momentsOnlyMedia }
                    )
                }
                item(key = "moments_search", contentType = "search") {
                    SearchBar(
                        value = momentsSearch,
                        onValueChange = { momentsSearch = it.take(160) },
                        placeholder = stringResource(R.string.explore_feed_search_hint),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (filteredMoments.isEmpty()) {
                    item(key = "moments_search_empty", contentType = "empty") {
                        MaodouEmptyState(
                            title = stringResource(R.string.explore_feed_search_empty),
                            icon = { ExploreEmptyStateIcon(EmptyStateType.SEARCH) },
                            action = {
                                MaodouButton(
                                    onClick = {
                                        momentsSearch = ""
                                        momentsOnlyMedia = false
                                    },
                                    style = MaodouButtonStyle.Tonal
                                ) {
                                    Text(stringResource(R.string.common_clear))
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    items(filteredMoments, key = { it.id }, contentType = { "public_post" }) { post ->
                        Surface(
                            shape = MaodouDesign.DesignShapes.card,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
                            tonalElevation = MaodouDesign.Elevation.subtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaodouDesign.DesignShapes.card)
                                .clickable { onOpenPost(post.id) }
                        ) {
                            Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Avatar(name = post.author.name, avatarUrl = post.author.avatar, size = AvatarSize.SM, isOnline = post.author.isOnline)
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (momentsSearch.isBlank()) AnnotatedString(post.author.name)
                                            else highlightedText(post.author.name, momentsSearch),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            relativeTime(post.createdAt),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        Icons.Outlined.Public,
                                        contentDescription = stringResource(R.string.explore_visibility_public),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                                    )
                                }
                                if (post.content.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                                    Text(
                                        if (momentsSearch.isBlank()) AnnotatedString(post.content)
                                        else highlightedText(post.content, momentsSearch),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (post.imageUrls.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                                    ImageGrid(post.imageUrls)
                                }
                                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { viewModel.toggleLike(post) }) {
                                        Icon(
                                            if (post.likedByMe) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                            contentDescription = stringResource(R.string.explore_like),
                                            tint = if (post.likedByMe) LikeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                                        )
                                    }
                                    Text(post.likeCount.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
                                    Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = stringResource(R.string.explore_comment), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(MaodouDesign.Size.iconCompact))
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                                    Text(post.commentCount.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(modifier = Modifier.weight(1f))
                                    MaodouButton(
                                        onClick = { onOpenAuthor(post.author.id) },
                                        style = MaodouButtonStyle.Text,
                                        modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                                    ) { Text(stringResource(R.string.explore_author_home)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


// G156：原私有副本（18 行）收敛到 ui/component/SearchHighlightText.kt，此处仅剩薄包装。
@Composable
private fun highlightedText(text: String, query: String): AnnotatedString {
    val (c, bg) = SearchHighlightAccent
    return com.maodouchat.ui.component.highlightedText(text, query, c, bg)
}
