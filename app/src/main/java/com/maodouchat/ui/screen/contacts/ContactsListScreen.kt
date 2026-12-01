package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.domain.contacts.ContactsIndexPolicy
import com.maodouchat.domain.contacts.FriendRequestFilterPolicy
import com.maodouchat.ui.component.CollapsingGlassLargeTopBar
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.component.ShimmerContactRow
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.util.ChromePreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 通讯录页面（Material 3 + Liquid Glass + 2x2 快捷网格 + 索引对齐与申请实时同步）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    onChatCreated: (String) -> Unit = {},
    onOpenScan: () -> Unit = {},
    onOpenMyQrCode: () -> Unit = {},
    onPendingBadgeCountChange: (Int) -> Unit = {},
    scrollToTopTrigger: Long = 0L,
    viewModel: ContactsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val motion = LocalMotionSettings.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val liquidGlass = LocalLiquidGlassEnabled.current
    val floatingDockOn by ChromePreferences.floatingDock.collectAsState()
    val floatingDock = liquidGlass && floatingDockOn
        val bottomPadding = if (floatingDock) FloatingBottomBarContentPadding else MaodouDesign.Spacing.bottomBarClearance

    var showGroupDialog by remember { mutableStateOf(false) }
    var showChannelDialog by remember { mutableStateOf(false) }
    var removeFriendTarget by remember { mutableStateOf<User?>(null) }
    var nicknameTarget by remember { mutableStateOf<User?>(null) }
    var contactActionTarget by remember { mutableStateOf<User?>(null) }
    var blockContactTarget by remember { mutableStateOf<User?>(null) }
    var friendRequestTarget by remember { mutableStateOf<User?>(null) }

    var handledRequestIds by remember { mutableStateOf(setOf<String>()) }
    var handledInviteIds by remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(state.incomingRequests, state.outgoingRequests) {
        val activeIds = (state.incomingRequests.map { it.id } + state.outgoingRequests.map { it.id }).toSet()
        handledRequestIds = handledRequestIds.intersect(activeIds)
    }
    LaunchedEffect(state.groupInvites) {
        handledInviteIds = handledInviteIds.intersect(state.groupInvites.map { it.id }.toSet())
    }
    LaunchedEffect(state.errorMessage) {
        if (state.errorMessage != null) {
            handledRequestIds = emptySet()
            handledInviteIds = emptySet()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.reloadContacts()
                viewModel.loadFriendRequests()
                viewModel.loadGroupInvites()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val searchFocusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    fun focusAddContactSearch() = scope.launch {
        delay(50)
        runCatching { searchFocusRequester.requestFocus() }
    }

    LaunchedEffect(state.createdChatId) {
        state.createdChatId?.let { chatId ->
            onChatCreated(chatId)
            viewModel.clearCreatedChat()
        }
    }

    val requestQuery = state.searchQuery.trim()
    val visibleIncoming = remember(state.incomingRequests, requestQuery, handledRequestIds) {
        FriendRequestFilterPolicy.filter(state.incomingRequests, requestQuery)
            .filterNot { it.id in handledRequestIds }
    }
    val visibleOutgoing = remember(state.outgoingRequests, requestQuery, handledRequestIds) {
        FriendRequestFilterPolicy.filter(state.outgoingRequests, requestQuery)
            .filterNot { it.id in handledRequestIds }
    }
    val visibleInvites = remember(state.groupInvites, handledInviteIds) {
        state.groupInvites.filterNot { it.id in handledInviteIds }
    }

    LaunchedEffect(visibleIncoming.size, visibleInvites.size) {
        onPendingBadgeCountChange(visibleIncoming.size + visibleInvites.size)
    }

    val grouped = state.grouped
    val letters = remember(grouped) { grouped.keys.toList() }
    val listState = rememberLazyListState()

    LaunchedEffect(scrollToTopTrigger) { if (scrollToTopTrigger > 0L) listState.animateScrollToItem(0) }

    ContactsCreateIntentEffect(
        onNewGroup = { showGroupDialog = true },
        onNewChannel = { showChannelDialog = true },
    )

    var scrollToBucket by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(scrollToBucket, visibleIncoming.size, visibleOutgoing.size, visibleInvites.size, grouped) {
        val bucket = scrollToBucket ?: return@LaunchedEffect
        val targetKey = if (bucket == "#") {
            grouped.keys.firstOrNull { !(it.length == 1 && it[0] in 'A'..'Z') }
        } else {
            bucket.takeIf { it in grouped }
        }
        if (targetKey != null) {
            val fixedCount = ContactsIndexPolicy.leadingFixedItemCount(
                incomingCount = visibleIncoming.size,
                outgoingCount = visibleOutgoing.size,
                groupInviteCount = visibleInvites.size,
                trailingActionRows = 1
            )
            val index = ContactsIndexPolicy.letterListIndex(
                orderedLetters = grouped.keys.toList(),
                sizes = grouped.mapValues { it.value.size },
                targetLetter = targetKey,
                leadingFixedItems = fixedCount
            )
            if (index >= 0) {
                if (motion.animationsEnabled) listState.animateScrollToItem(index)
                else listState.scrollToItem(index)
            }
        }
        scrollToBucket = null
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                CollapsingGlassLargeTopBar(
                    title = stringResource(R.string.nav_contacts),
                    subtitle = if (state.onlineCount > 0) stringResource(R.string.contacts_online_count, state.onlineCount) else null,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        IconButton(onClick = { showChannelDialog = true }) {
                            Icon(Icons.Outlined.Campaign, contentDescription = stringResource(R.string.chat_create_channel))
                        }
                        IconButton(onClick = onOpenScan) {
                            Icon(Icons.Outlined.QrCodeScanner, contentDescription = stringResource(R.string.contacts_scan))
                        }
                        IconButton(onClick = { focusAddContactSearch() }) {
                            Icon(Icons.Outlined.PersonAdd, contentDescription = stringResource(R.string.contacts_add_contact))
                        }
                    }
                )
            }
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                SearchBar(
                    value = state.searchQuery,
                    onValueChange = { viewModel.onSearchQueryChange(it) },
                    placeholder = stringResource(R.string.contacts_search_placeholder),
                    focusRequester = searchFocusRequester,
                    modifier = Modifier.padding(horizontal = com.maodouchat.ui.theme.MaodouDesign.Spacing.lg, vertical = com.maodouchat.ui.theme.MaodouDesign.Elevation.floating)
                )

                if (requestQuery.length < 2 && state.contacts.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(com.maodouchat.ui.theme.MaodouDesign.Spacing.compact),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = com.maodouchat.ui.theme.MaodouDesign.Spacing.lg, vertical = com.maodouchat.ui.theme.MaodouDesign.Spacing.xxs)
                    ) {
                        // 在线人数只在折叠大标题的副标题里出现一次；这里再写一遍会让同一屏
                        // 出现两个「在线 N」文本节点（读屏重复、按文本查找撞节点）。
                        FilterChip(
                            selected = state.onlineOnly,
                            onClick = { viewModel.setOnlineOnly(!state.onlineOnly) },
                            label = { Text(stringResource(R.string.contacts_filter_online_only)) }
                        )
                    }
                }

                when {
                    state.isLoading -> Column(modifier = Modifier.fillMaxSize()) {
                        repeat(10) { ShimmerContactRow() }
                    }
                    requestQuery.length >= 2 -> SearchResultList(
                        results = state.searchResults,
                        isSearching = state.isSearching,
                        searchFailed = state.searchFailed,
                        query = requestQuery,
                        friendIds = remember(state.contacts) { state.contacts.map { it.id }.toSet() },
                        pendingOutgoingIds = remember(state.outgoingRequests) { state.outgoingRequests.map { it.user.id }.toSet() },
                        onOpenChat = { viewModel.createDirectChat(it) },
                        onAddFriend = { friendRequestTarget = it },
                        onClearSearch = { viewModel.onSearchQueryChange("") }
                    )
                    else -> ContactsMainListArea(
                        state = state,
                        visibleIncoming = visibleIncoming,
                        visibleOutgoing = visibleOutgoing,
                        visibleInvites = visibleInvites,
                        grouped = grouped,
                        requestQuery = requestQuery,
                        bottomPadding = bottomPadding,
                        listState = listState,
                        motion = motion,
                        onRefresh = {
                            viewModel.reloadContacts()
                            viewModel.loadFriendRequests()
                            viewModel.loadGroupInvites()
                        },
                        onAcceptAllRequests = {
                            handledRequestIds = handledRequestIds + visibleIncoming.map { it.id }
                            viewModel.acceptAllFriendRequests()
                        },
                        onRejectAllRequests = {
                            handledRequestIds = handledRequestIds + visibleIncoming.map { it.id }
                            viewModel.rejectAllFriendRequests()
                        },
                        onAcceptRequest = { id ->
                            handledRequestIds = handledRequestIds + id
                            viewModel.acceptFriendRequest(id)
                        },
                        onRejectRequest = { id ->
                            handledRequestIds = handledRequestIds + id
                            viewModel.rejectFriendRequest(id)
                        },
                        onCancelRequest = { id ->
                            handledRequestIds = handledRequestIds + id
                            viewModel.cancelFriendRequest(id)
                        },
                        onBlockRequestUser = { blockContactTarget = it },
                        onAcceptInvite = { id ->
                            handledInviteIds = handledInviteIds + id
                            viewModel.acceptGroupInvite(id)
                        },
                        onDeclineInvite = { id ->
                            handledInviteIds = handledInviteIds + id
                            viewModel.declineGroupInvite(id)
                        },
                        onAddContact = { focusAddContactSearch() },
                        onNewGroup = { showGroupDialog = true },
                        onOpenScan = onOpenScan,
                        onOpenMyQrCode = onOpenMyQrCode,
                        onClearSearch = { viewModel.onSearchQueryChange("") },
                        onShowAllOnline = { viewModel.setOnlineOnly(false) },
                        onOpenContactChat = { viewModel.createDirectChat(it) },
                        onLongClickContact = { contactActionTarget = it },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        ContactsAlphabetOverlay(letters, { scrollToBucket = it })

        if (state.isCreatingChat) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(com.maodouchat.ui.theme.MaodouDesign.Size.controlDense), strokeWidth = com.maodouchat.ui.theme.MaodouDesign.Spacing.dense, color = MaterialTheme.colorScheme.primary)
            }
        }

        ContactsDialogs(
            state = state,
            viewModel = viewModel,
            showGroupDialog = showGroupDialog,
            onShowGroupDialogChange = { showGroupDialog = it },
            showChannelDialog = showChannelDialog,
            onShowChannelDialogChange = { showChannelDialog = it },
            contactActionTarget = contactActionTarget,
            onContactActionTargetChange = { contactActionTarget = it },
            blockContactTarget = blockContactTarget,
            onBlockContactTargetChange = { blockContactTarget = it },
            removeFriendTarget = removeFriendTarget,
            onRemoveFriendTargetChange = { removeFriendTarget = it },
            nicknameTarget = nicknameTarget,
            onNicknameTargetChange = { nicknameTarget = it },
            friendRequestTarget = friendRequestTarget,
            onFriendRequestTargetChange = { friendRequestTarget = it },
        )
    }
}

@Preview(showBackground = true, showSystemUi = true) @Composable
private fun ContactsScreenPreview() { MaodouchatTheme { ContactsScreen() } }
