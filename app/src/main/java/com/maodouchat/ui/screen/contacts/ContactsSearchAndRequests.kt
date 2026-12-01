package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.core.model.User
import com.maodouchat.domain.contacts.FriendRequestItem
import com.maodouchat.domain.contacts.GroupInviteItem
import com.maodouchat.domain.conversation.ContactSearchActionKind
import com.maodouchat.domain.conversation.contactSearchActionKind
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.component.FloatingBottomBarContentPadding
import com.maodouchat.ui.component.SearchHighlightAccent
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.unit.dp

@Composable
internal fun SearchResultList(
    results: List<User>,
    isSearching: Boolean,
    searchFailed: Boolean,
    query: String,
    friendIds: Set<String>,
    pendingOutgoingIds: Set<String>,
    onOpenChat: (User) -> Unit,
    onAddFriend: (User) -> Unit,
    onClearSearch: (() -> Unit)? = null
) {
    val motion = LocalMotionSettings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        Text(
            text = if (isSearching) {
                stringResource(R.string.contacts_searching, query)
            } else {
                pluralStringResource(R.plurals.contacts_search_results, results.size, query, results.size)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.smallGap)
        )
        if (isSearching && results.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconWide), strokeWidth = MaodouDesign.Elevation.card, color = MaterialTheme.colorScheme.primary)
            }
            return
        }
        if (results.isEmpty()) {
            MaodouEmptyState(
                title = stringResource(
                    if (searchFailed) R.string.contacts_search_failed
                    else R.string.contacts_no_matching_users
                ),
                message = stringResource(R.string.chat_empty_search_subtitle),
                icon = { ContactsEmptyStateIcon(EmptyStateType.SEARCH) },
                action = {
                    if (onClearSearch != null) {
                        MaodouButton(
                            onClick = onClearSearch,
                            style = MaodouButtonStyle.Tonal,
                        ) {
                            Text(stringResource(R.string.common_clear))
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            return
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = FloatingBottomBarContentPadding)
        ) {
            items(results, key = { it.id }, contentType = { "contact_result" }) { user ->
                Column(
                    modifier = Modifier.animateItem(
                        fadeInSpec = motion.listItemFadeInSpec(),
                        fadeOutSpec = motion.listItemFadeOutSpec(),
                        placementSpec = motion.listItemPlacementSpec()
                    )
                ) {
                    SearchUserRow(
                        user = user,
                        highlightQuery = query,
                        isFriend = user.id in friendIds,
                        requestPending = user.id in pendingOutgoingIds,
                        onOpenChat = { onOpenChat(user) },
                        onAddFriend = { onAddFriend(user) }
                    )
                    HorizontalDivider(
                        thickness = MaodouDesign.Stroke.hairline,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(start = MaodouDesign.Spacing.chatRowDividerStart)
                    )
                }
            }
            item(key = "search_footer", contentType = "footer") { Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg)) }
        }
    }
}

@Composable
internal fun SearchUserRow(
    user: User,
    onOpenChat: () -> Unit,
    onAddFriend: () -> Unit,
    highlightQuery: String = "",
    isFriend: Boolean = false,
    requestPending: Boolean = false
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MaodouDesign.Size.searchResultRowMinHeight)
            .clickable(onClick = onOpenChat)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact)
    ) {
        Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.MD, isOnline = user.isOnline)
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                if (highlightQuery.isBlank()) AnnotatedString(user.displayName)
                else highlightedText(user.displayName, highlightQuery),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (user.status.isNotBlank() && com.maodouchat.ui.component.localizedCustomStatusLabel(user.status) != stringResource(R.string.contacts_online)) {
                Text(
                    com.maodouchat.ui.component.localizedCustomStatusLabel(user.status),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        when (contactSearchActionKind(isFriend, requestPending)) {
            ContactSearchActionKind.START_CHAT -> {
                MaodouButton(
                    onClick = onOpenChat,
                    style = MaodouButtonStyle.Text,
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.contacts_start_chat), color = MaterialTheme.colorScheme.primary)
                }
            }
            ContactSearchActionKind.REQUEST_PENDING -> {
                Text(
                    stringResource(R.string.contacts_friend_request_pending),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ContactSearchActionKind.ADD_FRIEND -> {
                MaodouButton(
                    onClick = onAddFriend,
                    style = MaodouButtonStyle.Text,
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.contacts_add_friend), color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
internal fun FriendRequestRow(
    request: FriendRequestItem,
    onAccept: (() -> Unit)?,
    onReject: (() -> Unit)?,
    onCancel: (() -> Unit)? = null,
    onBlock: (() -> Unit)? = null,
    busy: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tinyGap)
            .clip(RoundedCornerShape(MaodouDesign.Radius.card))
            .then(
                if (onBlock != null) Modifier.combinedClickable(onClick = {}, onLongClick = onBlock)
                else Modifier
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.compact)
        ) {
            Avatar(name = request.user.name, avatarUrl = request.user.avatar, size = AvatarSize.MD, isOnline = request.user.isOnline)
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    request.user.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (request.message.isNotBlank()) {
                    Text(
                        request.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (request.outgoing) {
                    Text(
                        stringResource(R.string.contacts_friend_request_pending),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (onAccept != null && onReject != null) {
                MaodouButton(
                    onClick = onReject,
                    enabled = !busy,
                    style = MaodouButtonStyle.Text,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.contacts_friend_reject), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MaodouButton(
                    onClick = onAccept,
                    enabled = !busy,
                    style = MaodouButtonStyle.Filled,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.md),
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.tinyGap).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.contacts_friend_accept))
                }
            } else if (onCancel != null) {
                MaodouButton(
                    onClick = onCancel,
                    enabled = !busy,
                    style = MaodouButtonStyle.Text,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Text(stringResource(R.string.contacts_friend_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun GroupInviteRow(
    invite: GroupInviteItem,
    busy: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tinyGap)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.compact)
        ) {
            Box(
                modifier = Modifier
        .size(MaodouDesign.Size.notificationRowIcon)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.GroupAdd, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    invite.chatName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    pluralStringResource(R.plurals.contacts_group_invite_row_subtitle, invite.memberCount, invite.inviterName, invite.memberCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            MaodouButton(
                onClick = onDecline,
                enabled = !busy,
                style = MaodouButtonStyle.Text,
                contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(stringResource(R.string.contacts_group_invite_decline), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MaodouButton(
                onClick = onAccept,
                enabled = !busy,
                style = MaodouButtonStyle.Filled,
                contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.md),
                modifier = Modifier.padding(start = MaodouDesign.Spacing.tinyGap).defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(stringResource(R.string.contacts_group_invite_accept))
            }
        }
    }
}

@Composable
private fun highlightedText(text: String, query: String): AnnotatedString {
    val (c, bg) = SearchHighlightAccent
    return com.maodouchat.ui.component.highlightedText(text, query, c, bg)
}
