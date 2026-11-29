@file:Suppress("DEPRECATION")

package com.maodouchat.ui.screen.explore

import android.annotation.SuppressLint
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.domain.conversation.ExploreFeedFilterPolicy
import com.maodouchat.domain.conversation.ExploreShareTextPolicy
import com.maodouchat.network.ApiConfig
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.component.CollapsingGlassLargeTopBar
import com.maodouchat.ui.component.EmptyState
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.PullToRefreshLayout
import com.maodouchat.ui.component.ShimmerPostCard
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.ui.theme.Secondary
import com.maodouchat.util.ChromePreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun ExploreScreen(
    onNavigateTo: (String) -> Unit = {},
    onOpenPost: (String) -> Unit = {},
    onOpenAuthor: (String) -> Unit = {},
    scrollToTopTrigger: Long = 0L,
    viewModel: ExploreViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val motion = LocalMotionSettings.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val liquidGlass = LocalLiquidGlassEnabled.current
    val floatingDockOn by ChromePreferences.floatingDock.collectAsState()
    val floatingDock = liquidGlass && floatingDockOn
    val bottomPadding = if (floatingDock) FloatingBottomBarContentPadding else 84.dp

    var showScrollToTop by remember { mutableStateOf(false) }
    var feedSearch by rememberSaveable { mutableStateOf("") }
    val feedSearchFocus = remember { FocusRequester() }
    var requestFeedSearchFocus by remember { mutableIntStateOf(0) }
    var showOnlyMine by rememberSaveable { mutableStateOf(false) }
    var showOnlyMedia by rememberSaveable { mutableStateOf(false) }
    var composerExpanded by rememberSaveable { mutableStateOf(false) }
    val currentUserId = CurrentSession.ownerUserId()
    val filteredPosts = remember(uiState.posts, feedSearch, showOnlyMine, showOnlyMedia) {
        ExploreFeedFilterPolicy.filterFeed(uiState.posts, currentUserId, showOnlyMine, showOnlyMedia, feedSearch)
    }
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 9),
        onResult = { uris -> if (uris.isNotEmpty()) viewModel.addImages(uris) }
    )

    LaunchedEffect(uiState.errorMessage, uiState.infoMessage) {
        val message = uiState.errorMessage ?: uiState.infoMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeMessage()
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= layoutInfo.totalItemsCount - 3 && layoutInfo.totalItemsCount > 0
        }.distinctUntilChanged().collect { shouldLoadMore ->
            if (shouldLoadMore && feedSearch.isBlank()) viewModel.loadMore()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.entryNavigation.collect { target -> onNavigateTo(target) }
    }

    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > 0L) {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(uiState.publishRevision) {
        if (uiState.publishRevision > 0) {
            composerExpanded = false
            listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(uiState.composerText, uiState.imageDrafts, uiState.composerDraftRestored) {
        if (uiState.composerText.isNotBlank() || uiState.imageDrafts.isNotEmpty() || uiState.composerDraftRestored) {
            composerExpanded = true
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect { index ->
            showScrollToTop = index > 4
        }
    }
    LaunchedEffect(requestFeedSearchFocus) {
        if (requestFeedSearchFocus <= 0) return@LaunchedEffect
        listState.scrollToItem(0)
        delay(50)
        runCatching { feedSearchFocus.requestFocus() }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            CollapsingGlassLargeTopBar(
                title = stringResource(R.string.nav_explore),
                scrollBehavior = scrollBehavior,
                actions = {
                    IconButton(onClick = { requestFeedSearchFocus++ }) {
                        Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.contacts_search))
                    }
                    IconButton(onClick = { viewModel.onEntryClick("scan") }) {
                        Icon(Icons.Outlined.QrCodeScanner, contentDescription = stringResource(R.string.explore_scan))
                    }
                    IconButton(onClick = viewModel::refresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.explore_refresh))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent,
        floatingActionButton = {
            if (showScrollToTop) {
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.navigationBarsPadding().padding(bottom = bottomPadding - 20.dp)
                ) {
                    Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.explore_back_to_top))
                }
            }
        }
    ) { padding ->
        PullToRefreshLayout(
            isRefreshing = uiState.isLoading,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                stickyHeader(key = "feed_header") {
                    ExploreFeedHeader(
                        feedSearch = feedSearch,
                        onFeedSearchChange = { feedSearch = it },
                        focusRequester = feedSearchFocus,
                        showOnlyMine = showOnlyMine,
                        onToggleOnlyMine = { showOnlyMine = !showOnlyMine },
                        showOnlyMedia = showOnlyMedia,
                        onToggleOnlyMedia = { showOnlyMedia = !showOnlyMedia },
                        onOpenMoments = { viewModel.onEntryClick("moments") },
                        onOpenNearby = { viewModel.onEntryClick("nearby") }
                    )
                }
                if (uiState.composerDraftRestored) {
                    item(key = "composer_draft_hint", contentType = "draft_hint") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Secondary.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Outlined.EditNote, contentDescription = null, tint = Secondary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.explore_composer_draft_restored),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.dismissComposerDraftHint() },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(stringResource(R.string.common_close), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item(key = "composer", contentType = "composer") {
                    CompactComposer(
                        expanded = composerExpanded,
                        onExpand = { composerExpanded = true },
                        onCollapse = { composerExpanded = false },
                        text = uiState.composerText,
                        imageDrafts = uiState.imageDrafts,
                        visibilityOptions = viewModel.visibilityOptions,
                        selectedVisibility = uiState.selectedVisibility,
                        isPublishing = uiState.isPublishing,
                        canPublish = uiState.canPublish,
                        visibilityReady = uiState.isVisibilityReady,
                        onTextChange = viewModel::onComposerTextChange,
                        onPickImages = {
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onPasteImages = {
                            scope.launch {
                                pasteClipboardPostImage(context) { uri -> viewModel.addImages(listOf(uri)) }
                            }
                        },
                        onRemoveImage = viewModel::removeImage,
                        onRetryImage = viewModel::retryDraftImage,
                        onVisibilitySelected = viewModel::onVisibilitySelected,
                        onClear = {
                            viewModel.clearComposer()
                            composerExpanded = false
                        },
                        onPublish = viewModel::publishPost
                    )
                }

                when {
                    uiState.isLoading && uiState.posts.isEmpty() -> item(key = "loading", contentType = "loading") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ShimmerPostCard()
                            ShimmerPostCard()
                        }
                    }
                    uiState.posts.isEmpty() && !uiState.feedErrorMessage.isNullOrBlank() ->
                        item(key = "feed_error", contentType = "empty") {
                            EmptyState(
                                title = stringResource(R.string.explore_posts_load_failed),
                                subtitle = uiState.feedErrorMessage,
                                type = EmptyStateType.NETWORK_ERROR,
                                actionText = stringResource(R.string.empty_state_retry),
                                onAction = { viewModel.refresh() }
                            )
                        }
                    uiState.posts.isEmpty() -> item(key = "empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.explore_empty_title),
                            subtitle = stringResource(R.string.explore_empty_subtitle),
                            type = EmptyStateType.MOMENTS,
                            actionText = stringResource(R.string.explore_empty_action),
                            onAction = {
                                composerExpanded = true
                                scope.launch { listState.animateScrollToItem(1) }
                            }
                        )
                    }
                    filteredPosts.isEmpty() -> item(key = "search_empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.explore_feed_search_empty),
                            subtitle = stringResource(R.string.chat_empty_search_subtitle),
                            type = EmptyStateType.SEARCH,
                            actionText = stringResource(R.string.common_clear),
                            onAction = {
                                feedSearch = ""
                                showOnlyMine = false
                                showOnlyMedia = false
                            }
                        )
                    }
                    else -> items(filteredPosts, key = { it.id }, contentType = { "post" }) { post ->
                        PostCard(
                            post = post,
                            modifier = Modifier.animateItem(
                                fadeInSpec = motion.listItemFadeInSpec(),
                                fadeOutSpec = motion.listItemFadeOutSpec(),
                                placementSpec = motion.listItemPlacementSpec()
                            ),
                            onLike = { viewModel.toggleLike(post) },
                            onComment = { onOpenPost(post.id) },
                            onDelete = { viewModel.requestDeletePost(post.id) },
                            onEdit = { viewModel.requestEditPost(post.id) },
                            onReport = { viewModel.reportPost(post) },
                            onBlock = { viewModel.blockPostAuthor(post.author.id) },
                            onShowLikers = { viewModel.openLikers(post.id) },
                            onOpenPost = { onOpenPost(post.id) },
                            onOpenAuthor = { onOpenAuthor(post.author.id) },
                            onShare = {
                                val shareText = ExploreShareTextPolicy.buildShareText(
                                    post = post,
                                    baseUrl = ApiConfig.BASE_URL
                                )
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(sendIntent, context.getString(R.string.chat_share))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        )
                    }
                }

                if (uiState.isLoadingMore) {
                    item(key = "loading_more", contentType = "loading") { LoadingMoreBlock() }
                }
            }
        }
    }

    ExploreFeedDialogs(uiState = uiState, viewModel = viewModel, onOpenAuthor = onOpenAuthor)
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun ExploreScreenPreview() {
    MaodouchatTheme { ExploreScreen() }
}
