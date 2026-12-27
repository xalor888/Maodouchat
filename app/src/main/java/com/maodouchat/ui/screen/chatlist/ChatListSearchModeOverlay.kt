package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.groups.ChannelDiscoveryPolicy
import com.maodouchat.network.ApiConfig
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RecentPublicChannels

/**
 * Dedicated inline chat search state: recent search history + grouped results (Contacts / Groups / Messages).
 */
internal class ChatSearchSections(
    val matchingChats: List<Chat>,
    val messageMatches: List<Chat>,
    val directMatches: List<Chat>,
    val groupMatches: List<Chat>,
    val channelMatches: List<Chat> = emptyList(),
)

internal fun buildChatSearchSections(
    matchingChats: List<Chat>,
    messageMatchedChatIds: Set<String>,
): ChatSearchSections = ChatSearchSections(
    matchingChats = matchingChats,
    messageMatches = matchingChats.filter { it.id in messageMatchedChatIds },
    directMatches = matchingChats.filter { !it.isGroup && !it.isChannel && it.id !in messageMatchedChatIds },
    groupMatches = matchingChats.filter { it.isGroup && !it.isChannel && it.id !in messageMatchedChatIds },
    channelMatches = matchingChats.filter { it.isChannel && it.id !in messageMatchedChatIds },
)

@Composable
internal fun rememberChatSearchSections(
    matchingChats: List<Chat>,
    messageMatchedChatIds: Set<String>,
): ChatSearchSections = remember(matchingChats, messageMatchedChatIds) {
    buildChatSearchSections(matchingChats, messageMatchedChatIds)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatListSearchOverlay(
    query: String,
    recentQueries: List<String>,
    state: ChatListUiState,
    floatingDock: Boolean,
    bottomBarOverlays: Boolean,
    onSelectRecent: (String) -> Unit,
    onClearRecents: () -> Unit,
    onChatClick: (Chat) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPublicChannel: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val trimmed = query.trim()
    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val layoutMode = rememberChatListLayoutMode()
    // 分组结果原先在 LazyColumn 的内容 lambda 里现算：那个 lambda 每次滚动/重组都会
    // 重新执行，于是每帧都对全部会话重跑 3 遍 filter（`in Set` + isGroup 判定）。
    // 这里按 (会话列表, 命中会话 id 集合) 缓存，滚动不再重算。
    val searchSections = rememberChatSearchSections(state.filteredChats, state.messageMatchedChatIds)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = PaddingValues(
            top = MaodouDesign.Spacing.xs,
            bottom = when {
                !bottomBarOverlays -> navigationBarInset + MaodouDesign.Spacing.md
                floatingDock -> FloatingBottomBarContentPadding
                else -> MaodouDesign.Spacing.bottomBarClearance
            }
        )
    ) {
        if (trimmed.isEmpty()) {
            if (recentQueries.isNotEmpty()) {
                item(key = "recent-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tight),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.global_search_recent_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                        MaodouButton(
                            onClick = onClearRecents,
                            style = MaodouButtonStyle.Text,
                            modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                        ) {
                            Text(stringResource(R.string.global_search_recent_clear))
                        }
                    }
                }
                item(key = "recent-chips") {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
                    ) {
                        recentQueries.forEach { term ->
                            AssistChip(
                                onClick = { onSelectRecent(term) },
                                label = { Text(term) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.History,
                                        contentDescription = null,
                                        modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                                    )
                                }
                            )
                        }
                    }
                }
            }

            item(key = "global-search-shortcut") {
                Surface(
                    shape = MaodouDesign.DesignShapes.pill,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)
                        .clickable { onOpenGlobalSearch() }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = MaodouDesign.Size.topBarCollapsedHeight)
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(MaodouDesign.Spacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.global_search_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.global_search_placeholder),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            return@LazyColumn
        }

        val matchingChats = searchSections.matchingChats
        val messageMatches = searchSections.messageMatches
        val directMatches = searchSections.directMatches
        val groupMatches = searchSections.groupMatches
        val channelMatches = searchSections.channelMatches
        val publicChannelShortcut = ChannelDiscoveryPolicy.shouldShowSearchChannelShortcut(
            rawQuery = trimmed,
            hasLocalMatches = matchingChats.isNotEmpty(),
            trustedBaseUrl = ApiConfig.BASE_URL,
        )

        if (publicChannelShortcut != null) {
            item(key = "public-channel-shortcut") {
                PublicChannelSearchShortcutRow(
                    username = publicChannelShortcut.username,
                    onClick = {
                        RecentPublicChannels.push(context, publicChannelShortcut.username)
                        onOpenPublicChannel(publicChannelShortcut.username)
                    },
                )
            }
        }

        if (matchingChats.isEmpty()) {
            item(key = "search-empty") {
                MaodouEmptyState(
                    title = stringResource(R.string.chat_empty_search_title),
                    message = stringResource(R.string.chat_empty_search_subtitle).takeIf { it.isNotBlank() },
                    action = {
                        MaodouButton(
                            onClick = onOpenGlobalSearch,
                            style = MaodouButtonStyle.Tonal,
                        ) {
                            Text(stringResource(R.string.global_search_title))
                        }
                    },
                )
            }
            return@LazyColumn
        }

        if (directMatches.isNotEmpty()) {
            item(key = "section-direct") {
                SearchGroupHeader(stringResource(R.string.chat_private))
            }
            items(directMatches, key = { "search_d_${it.id}" }) { chat ->
                ChatListItem(
                    chat = chat,
                    draft = state.drafts[chat.id],
                    typingUserId = state.typingByChat[chat.id],
                    scheduledCount = state.scheduledByChat[chat.id] ?: 0,
                    searchQuery = query,
                    isLocked = chat.id in state.lockedChatIds,
                    isSecret = chat.id in state.secretChatIds,
                    receipt = state.receiptsByChat[chat.id],
                    layoutMode = layoutMode,
                    onClick = {
                        RecentSearches.push(context, trimmed)
                        onChatClick(chat)
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }
        }

        if (groupMatches.isNotEmpty()) {
            item(key = "section-groups") {
                SearchGroupHeader(stringResource(R.string.chat_group))
            }
            items(groupMatches, key = { "search_g_${it.id}" }) { chat ->
                ChatListItem(
                    chat = chat,
                    draft = state.drafts[chat.id],
                    typingUserId = state.typingByChat[chat.id],
                    scheduledCount = state.scheduledByChat[chat.id] ?: 0,
                    searchQuery = query,
                    isLocked = chat.id in state.lockedChatIds,
                    isSecret = chat.id in state.secretChatIds,
                    receipt = state.receiptsByChat[chat.id],
                    layoutMode = layoutMode,
                    onClick = {
                        RecentSearches.push(context, trimmed)
                        onChatClick(chat)
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }
        }

        if (channelMatches.isNotEmpty()) {
            item(key = "section-channels") {
                SearchGroupHeader(stringResource(R.string.chat_detail_channel_header))
            }
            items(channelMatches, key = { "search_ch_${it.id}" }) { chat ->
                ChatListItem(
                    chat = chat,
                    draft = state.drafts[chat.id],
                    typingUserId = state.typingByChat[chat.id],
                    scheduledCount = state.scheduledByChat[chat.id] ?: 0,
                    searchQuery = query,
                    isLocked = chat.id in state.lockedChatIds,
                    isSecret = chat.id in state.secretChatIds,
                    receipt = state.receiptsByChat[chat.id],
                    layoutMode = layoutMode,
                    onClick = {
                        RecentSearches.push(context, trimmed)
                        onChatClick(chat)
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }
        }

        if (messageMatches.isNotEmpty()) {
            item(key = "section-messages") {
                SearchGroupHeader(stringResource(R.string.notif_center_subtitle_message))
            }
            items(messageMatches, key = { "search_m_${it.id}" }) { chat ->
                ChatListItem(
                    chat = chat,
                    draft = state.drafts[chat.id],
                    typingUserId = state.typingByChat[chat.id],
                    scheduledCount = state.scheduledByChat[chat.id] ?: 0,
                    searchQuery = query,
                    isLocked = chat.id in state.lockedChatIds,
                    isSecret = chat.id in state.secretChatIds,
                    receipt = state.receiptsByChat[chat.id],
                    layoutMode = layoutMode,
                    onClick = {
                        RecentSearches.push(context, trimmed)
                        onChatClick(chat)
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.chatListDividerStart),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }
        }

        item(key = "deep-search-cta") {
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
            MaodouButton(
                onClick = {
                    RecentSearches.push(context, trimmed)
                    onOpenGlobalSearch()
                },
                style = MaodouButtonStyle.Tonal,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                    .padding(horizontal = MaodouDesign.Spacing.lg)
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                Spacer(Modifier.width(MaodouDesign.Spacing.sm))
                Text(stringResource(R.string.global_search_title))
            }
        }
    }
}

@Composable
private fun SearchGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = MaodouDesign.Spacing.lg, end = MaodouDesign.Spacing.lg, top = MaodouDesign.Spacing.md, bottom = MaodouDesign.Spacing.xs)
    )
}
