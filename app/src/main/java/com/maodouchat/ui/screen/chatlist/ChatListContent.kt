package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ArchiveSuggestionDisplayPolicy
import com.maodouchat.domain.conversation.ChatListReceiptPolicy
import com.maodouchat.navigation.MainTab
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.PullToRefreshLayout
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.component.SwipeableChatItem
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.theme.MaodouDesign

internal val ChatListContentWindowInsets = WindowInsets(0, 0, 0, 0)

/**
 * 会话列表主体：支持独立搜索态（最近搜索 + 分组结果）、按文件夹独立保留滚动位置、单开滑动互斥、底部悬浮边缘穿透。
 */
@Composable
internal fun ChatListContent(
    paddingValues: PaddingValues,
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    floatingDock: Boolean,
    bottomBarOverlays: Boolean,
    motion: com.maodouchat.ui.theme.MotionSettings,
    menuChat: Chat?,
    publicBanner: String?,
    showMissedCallsSheet: Boolean,
    showFolderManager: Boolean,
    showCreateFolder: Boolean,
    onMenuChatChange: (Chat?) -> Unit,
    onPublicBannerChange: (String?) -> Unit,
    onShowMissedCallsSheetChange: (Boolean) -> Unit,
    onShowFolderManagerChange: (Boolean) -> Unit,
    onShowCreateFolderChange: (Boolean) -> Unit,
    onChatClick: (String) -> Unit,
    onNavigateToTab: (Int) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenGroupDetail: (String) -> Unit,
    onOpenMediaCenter: (String) -> Unit,
    onOpenNotificationCenter: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenScan: () -> Unit,
    onOpenStarredMessages: (String) -> Unit,
    onVideoCall: (String, String) -> Unit,
    onVoiceCall: (String, String) -> Unit,
    scrollToTopTrigger: Long = 0L,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var inlineSearchOpen by rememberSaveable { mutableStateOf(false) }
    var recentSearches by remember(inlineSearchOpen) { mutableStateOf(RecentSearches.load(context)) }
    val searchFocusRequester = remember { FocusRequester() }
    val isSearchActive = inlineSearchOpen || state.searchQuery.isNotBlank()

    var openedSwipeChatId by remember { mutableStateOf<String?>(null) }
    val folderStateHolder = rememberSaveableStateHolder()
    val folderKey = "${state.showArchived}:${state.selectedFolderId ?: "__all__"}"

    LaunchedEffect(state.selectionMode, folderKey) {
        openedSwipeChatId = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = paddingValues.calculateTopPadding())
            .testTag("chatListBody")
    ) {
        val bannerText = publicBanner ?: state.realtimeBanner
        AnimatedVisibility(visible = !bannerText.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    bannerText.orEmpty(),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = { onPublicBannerChange(null); viewModel.clearRealtimeBanner() }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close))
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
        ) {
            SearchBar(
                value = state.searchQuery,
                onValueChange = { next ->
                    if (next.isNotBlank() && !inlineSearchOpen) inlineSearchOpen = true
                    viewModel.onSearchQueryChange(next)
                },
                placeholder = stringResource(R.string.global_search_chats_placeholder),
                onSearch = {
                    val trimmed = state.searchQuery.trim()
                    if (trimmed.isNotEmpty()) {
                        recentSearches = RecentSearches.push(context, trimmed)
                    }
                    inlineSearchOpen = true
                },
                focusRequester = searchFocusRequester,
                useGlass = false,
                onFocusChange = { focused -> if (focused) inlineSearchOpen = true },
                modifier = Modifier.weight(1f).testTag("chatListSearchInput")
            )
            AnimatedVisibility(visible = isSearchActive) {
                MaodouButton(
                    onClick = {
                        viewModel.onSearchQueryChange("")
                        inlineSearchOpen = false
                        focusManager.clearFocus()
                    },
                    style = MaodouButtonStyle.Text,
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }

        if (isSearchActive) {
            ChatListSearchOverlay(
                query = state.searchQuery,
                recentQueries = recentSearches,
                state = state,
                floatingDock = floatingDock,
                bottomBarOverlays = bottomBarOverlays,
                onSelectRecent = { term ->
                    viewModel.onSearchQueryChange(term)
                    inlineSearchOpen = true
                },
                onClearRecents = {
                    RecentSearches.clear(context)
                    recentSearches = emptyList()
                },
                onChatClick = { chat ->
                    focusManager.clearFocus()
                    onChatClick(chat.id)
                },
                onOpenGlobalSearch = {
                    focusManager.clearFocus()
                    onOpenGlobalSearch()
                }
            )
            return@Column
        }

        ChatFolderStrip(
            folders = state.folders,
            selectedFolderId = state.selectedFolderId,
            secretChatCount = state.secretChatIds.size,
            lockedChatCount = state.lockedChatIds.size,
            unreadInFolder = { state.unreadInFolder(it) },
            onSelectFolder = { nextFolder ->
                if (state.selectionMode) viewModel.exitSelectionMode()
                viewModel.selectFolder(nextFolder)
            },
            onManage = { onShowFolderManagerChange(true) },
            onCreate = { onShowCreateFolderChange(true) }
        )

        if (state.showUnreadPriorityHint) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.setUnreadPriorityEnabled(false) }
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
                    .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.tight)
            ) {
                Icon(
                    Icons.Outlined.Notifications,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    stringResource(R.string.chat_unread_priority_hint, state.unreadChatCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                MaodouButton(
                    onClick = { viewModel.setUnreadPriorityEnabled(false) },
                    style = MaodouButtonStyle.Text,
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.chat_unread_priority_hint_dismiss))
                }
            }
        }

        if (state.missedCalls.isNotEmpty()) {
            MissedCallsCard(calls = state.missedCalls, onOpen = {
                onShowMissedCallsSheetChange(true)
                viewModel.markMissedCallsRead()
            })
        }

        if (state.archiveSuggestions.isNotEmpty()) {
            ArchiveSuggestionsCard(
                suggestions = ArchiveSuggestionDisplayPolicy.preview(state.archiveSuggestions),
                chatsById = state.chats.associateBy { it.id },
                onArchive = { chatId ->
                    state.chats.firstOrNull { it.id == chatId }?.let { viewModel.archiveChatFromSuggestion(it) }
                },
                onDismissOne = viewModel::dismissArchiveSuggestion,
                onDismissAll = viewModel::dismissAllArchiveSuggestions
            )
        }

        when {
            state.isLoading && state.chats.isEmpty() -> ShimmerChatList()
            else -> PullToRefreshLayout(
                isRefreshing = state.isLoading,
                onRefresh = { viewModel.refresh() },
                modifier = Modifier.fillMaxSize()
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (state.isLoading) {
                        LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth().height(MaodouDesign.Spacing.xxs),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (state.filteredChats.isEmpty()) {
                        EmptyChatState(
                            hasSearchQuery = state.searchQuery.isNotBlank(),
                            showArchived = state.showArchived,
                            selectedFolderId = state.selectedFolderId,
                            loadError = if (state.errorMessage != null && state.chats.isEmpty()) {
                                com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                                    state.errorMessage,
                                    stringResource(R.string.chat_refresh_failed_cached)
                                )
                            } else {
                                null
                            },
                            onRetry = { viewModel.refresh() },
                            onAddContact = { onNavigateToTab(MainTab.CONTACTS) },
                            onScan = onOpenScan
                        )
                    } else {
                        folderStateHolder.SaveableStateProvider(key = folderKey) {
                            val listState = rememberLazyListState()
                            LaunchedEffect(listState.isScrollInProgress) {
                                if (listState.isScrollInProgress && openedSwipeChatId != null) {
                                    openedSwipeChatId = null
                                }
                            }
                            LaunchedEffect(scrollToTopTrigger) {
                                if (scrollToTopTrigger > 0L) {
                                    listState.animateScrollToItem(0)
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .imePadding(),
                                contentPadding = PaddingValues(
                                    bottom = when {
                                        // 多选 dock 的总占位 = 导航条 inset + 下边距 + 64dp 条高 + 上边距；
                                        // 与 ChatListBatchBarMetrics 同源，避免列表底部多留一截死区（W38 P2-2）。
                                        state.selectionMode ->
                                            navigationBarInset +
                                                ChatListBatchBarMetrics.Height +
                                                ChatListBatchBarMetrics.TopMargin +
                                                ChatListBatchBarMetrics.BottomMargin
                                        // 底部有 tab 栏才留出整条让位空间；宽屏底部没有栏，
                                        // 只留系统导航条 inset（+ 一小段间距），否则会多出一大片死区。
                                        !bottomBarOverlays -> navigationBarInset + MaodouDesign.Spacing.md
                                        floatingDock -> FloatingBottomBarContentPadding
                                        else -> MaodouDesign.Spacing.bottomBarClearance
                                    }
                                )
                            ) {
                                val archivedCount = state.chats.count { it.archived }
                                if (!state.showArchived && archivedCount > 0) {
                                    item(key = "archive-row") {
                                        ChatListArchiveShortcutRow(archivedCount = archivedCount) {
                                            if (state.selectionMode) viewModel.exitSelectionMode()
                                            viewModel.setShowArchived(true)
                                        }
                                    }
                                }
                                items(state.filteredChats, key = { it.id }) { chat ->
                                    val isUnread = ChatListReceiptPolicy.showUnreadBadge(chat.unreadCount, chat.markedUnread)
                                    SwipeableChatItem(
                                        isPinned = chat.pinnedAt > 0,
                                        isMuted = chat.notificationsMuted,
                                        isArchived = chat.archived,
                                        isUnread = isUnread,
                                        onPin = { viewModel.togglePinned(chat.id) },
                                        onToggleRead = { viewModel.toggleMarkedUnread(chat.id) },
                                        onMute = { viewModel.toggleNotificationsMuted(chat.id) },
                                        onArchive = { viewModel.toggleArchived(chat.id) },
                                        onDelete = { viewModel.deleteChat(chat.id) },
                                        isOpened = openedSwipeChatId == chat.id,
                                        onOpenStateChange = { open ->
                                            openedSwipeChatId = if (open) chat.id else if (openedSwipeChatId == chat.id) null else openedSwipeChatId
                                        },
                                        swipeEnabled = !state.selectionMode,
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = motion.listItemFadeInSpec(),
                                            fadeOutSpec = motion.listItemFadeOutSpec(),
                                            placementSpec = motion.listItemPlacementSpec()
                                        )
                                    ) {
                                        ChatListItem(
                                            chat = chat,
                                            draft = state.drafts[chat.id],
                                            typingUserId = state.typingByChat[chat.id],
                                            scheduledCount = state.scheduledByChat[chat.id] ?: 0,
                                            searchQuery = state.searchQuery,
                                            isLocked = chat.id in state.lockedChatIds,
                                            isSecret = chat.id in state.secretChatIds,
                                            identityChanged = !chat.isGroup && chat.participants.firstOrNull()?.id in state.identityChangedUserIds,
                                            isDeleting = chat.id in state.deletingChatIds,
                                            isSelecting = state.selectionMode,
                                            isSelected = chat.id in state.selectedChatIds,
                                            receipt = state.receiptsByChat[chat.id],
                                            onClick = {
                                                if (state.selectionMode) viewModel.toggleSelectChat(chat.id)
                                                else onChatClick(chat.id)
                                            },
                                            onLongClick = {
                                                if (state.selectionMode) viewModel.toggleSelectChat(chat.id)
                                                else onMenuChatChange(chat)
                                            },
                                            onBadgeClick = { viewModel.toggleMarkedUnread(chat.id) }
                                        )
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
