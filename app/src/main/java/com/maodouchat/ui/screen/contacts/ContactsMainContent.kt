package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.core.model.User
import com.maodouchat.domain.contacts.ContactsUiState
import com.maodouchat.domain.contacts.FriendRequestItem
import com.maodouchat.domain.contacts.GroupInviteItem
import com.maodouchat.ui.component.PullToRefreshLayout
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MotionSettings

/**
 * 通讯录空态图标。
 *
 * 与设置页 / 会话列表空态同一套：单色图标 + `onSurfaceVariant`，尺寸走 [MaodouDesign.Size.iconLarge]。
 */
@Composable
internal fun ContactsEmptyStateIcon(type: EmptyStateType) {
    val vector = when (type) {
        EmptyStateType.SEARCH -> Icons.Outlined.SearchOff
        EmptyStateType.CONTACTS -> Icons.Outlined.Inbox
        EmptyStateType.MOMENTS -> Icons.Outlined.Inbox
        EmptyStateType.CHAT_LIST -> Icons.Outlined.Inbox
        EmptyStateType.NETWORK_ERROR -> Icons.Outlined.Inbox
        EmptyStateType.GENERIC -> Icons.Outlined.Inbox
    }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(MaodouDesign.Size.iconLarge),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactsMainListArea(
    state: ContactsUiState,
    visibleIncoming: List<FriendRequestItem>,
    visibleOutgoing: List<FriendRequestItem>,
    visibleInvites: List<GroupInviteItem>,
    grouped: Map<String, List<User>>,
    requestQuery: String,
    bottomPadding: Dp,
    listState: LazyListState,
    motion: MotionSettings,
    onRefresh: () -> Unit,
    onAcceptAllRequests: () -> Unit,
    onRejectAllRequests: () -> Unit,
    onAcceptRequest: (String) -> Unit,
    onRejectRequest: (String) -> Unit,
    onCancelRequest: (String) -> Unit,
    onBlockRequestUser: (User) -> Unit,
    onAcceptInvite: (String) -> Unit,
    onDeclineInvite: (String) -> Unit,
    onAddContact: () -> Unit,
    onNewGroup: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenMyQrCode: () -> Unit,
    onClearSearch: () -> Unit,
    onShowAllOnline: () -> Unit,
    onOpenContactChat: (User) -> Unit,
    onLongClickContact: (User) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxWidth()) {
        PullToRefreshLayout(
            isRefreshing = state.isLoading || state.isFriendActionBusy,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                contentPadding = PaddingValues(bottom = bottomPadding, end = MaodouDesign.Size.controlDense)
            ) {
                if (visibleIncoming.isNotEmpty()) {
                    item(key = "incoming_header", contentType = "section_header") {
                        ContactsSectionHeaderRow(
                            title = stringResource(R.string.contacts_friend_requests_incoming),
                            count = visibleIncoming.size,
                            showBatchActions = requestQuery.isBlank() && visibleIncoming.size > 1,
                            busy = state.isFriendActionBusy,
                            onAcceptAll = onAcceptAllRequests,
                            onRejectAll = onRejectAllRequests
                        )
                    }
                    items(visibleIncoming, key = { "in_${it.id}" }, contentType = { "friend_request" }) { req ->
                        Box(
                            modifier = Modifier.animateItem(
                                fadeInSpec = motion.listItemFadeInSpec(),
                                fadeOutSpec = motion.listItemFadeOutSpec(),
                                placementSpec = motion.listItemPlacementSpec()
                            )
                        ) {
                            FriendRequestRow(
                                request = req,
                                busy = state.isFriendActionBusy,
                                onAccept = { onAcceptRequest(req.id) },
                                onReject = { onRejectRequest(req.id) },
                                onBlock = { onBlockRequestUser(req.user) }
                            )
                        }
                    }
                }
                if (visibleOutgoing.isNotEmpty()) {
                    item(key = "outgoing_header", contentType = "section_header") {
                        ContactsSectionHeaderRow(
                            title = stringResource(R.string.contacts_friend_requests_outgoing),
                            count = visibleOutgoing.size
                        )
                    }
                    items(visibleOutgoing, key = { "out_${it.id}" }, contentType = { "friend_request_out" }) { req ->
                        FriendRequestRow(
                            request = req,
                            busy = state.isFriendActionBusy,
                            onAccept = null,
                            onReject = null,
                            onCancel = { onCancelRequest(req.id) }
                        )
                    }
                }
                if (visibleInvites.isNotEmpty()) {
                    item(key = "group_invites_header", contentType = "section_header") {
                        ContactsSectionHeaderRow(
                            title = stringResource(R.string.contacts_group_invites_title),
                            count = visibleInvites.size
                        )
                    }
                    items(visibleInvites, key = { "gi_${it.id}" }, contentType = { "group_invite" }) { invite ->
                        GroupInviteRow(
                            invite = invite,
                            busy = state.isGroupInviteBusy,
                            onAccept = { onAcceptInvite(invite.id) },
                            onDecline = { onDeclineInvite(invite.id) }
                        )
                    }
                }

                // 空态自带「搜索 / 扫一扫」两个动作，此时再摆一张含「扫一扫」的快捷卡片
                // 会让同一屏出现两个同名按钮（读屏会念两遍，按文本查找也会撞到 2 个节点）。
                if (state.contacts.isNotEmpty() || state.filteredContacts.isNotEmpty()) {
                    item(key = "quick_actions_grid", contentType = "quick_actions_grid") {
                        ContactsQuickActionsGrid(
                            onAddContact = onAddContact,
                            onNewGroup = onNewGroup,
                            onOpenScan = onOpenScan,
                            onOpenMyQrCode = onOpenMyQrCode
                        )
                    }
                }

                if (state.filteredContacts.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        when {
                            requestQuery.isNotEmpty() -> MaodouEmptyState(
                                title = stringResource(R.string.contacts_no_matching_users),
                                message = stringResource(R.string.chat_empty_search_subtitle),
                                icon = { ContactsEmptyStateIcon(EmptyStateType.SEARCH) },
                                action = {
                                    MaodouButton(
                                        onClick = onClearSearch,
                                        style = MaodouButtonStyle.Tonal,
                                    ) {
                                        Text(stringResource(R.string.common_clear))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            state.onlineOnly && state.contacts.isNotEmpty() -> MaodouEmptyState(
                                title = stringResource(R.string.contacts_online_empty),
                                message = stringResource(R.string.contacts_filter_online_only),
                                icon = { ContactsEmptyStateIcon(EmptyStateType.CONTACTS) },
                                action = {
                                    MaodouButton(
                                        onClick = onShowAllOnline,
                                        style = MaodouButtonStyle.Tonal,
                                    ) {
                                        Text(stringResource(R.string.contacts_show_all))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            else -> MaodouEmptyState(
                                title = stringResource(R.string.contacts_empty_title),
                                message = stringResource(R.string.contacts_empty_subtitle),
                                icon = { ContactsEmptyStateIcon(EmptyStateType.CONTACTS) },
                                action = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        MaodouButton(
                                            onClick = onAddContact,
                                            style = MaodouButtonStyle.Filled,
                                        ) {
                                            Text(stringResource(R.string.contacts_empty_action_search))
                                        }
                                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                                        MaodouButton(
                                            onClick = onOpenScan,
                                            style = MaodouButtonStyle.Outlined,
                                        ) {
                                            Text(stringResource(R.string.contacts_empty_action_scan))
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                grouped.forEach { (letter, users) ->
                    stickyHeader(key = "header_$letter", contentType = "letter_header") {
                        ContactsLetterHeader(letter)
                    }

                    users.forEachIndexed { index, user ->
                        item(key = "contact_${user.id}", contentType = "contact") {
                            val rowShape = when {
                                users.size == 1 -> RoundedCornerShape(MaodouDesign.Radius.card)
                                index == 0 -> RoundedCornerShape(topStart = MaodouDesign.Radius.card, topEnd = MaodouDesign.Radius.card)
                                index == users.lastIndex -> RoundedCornerShape(bottomStart = MaodouDesign.Radius.card, bottomEnd = MaodouDesign.Radius.card)
                                else -> RoundedCornerShape(0.dp)
                            }
                            Surface(
                                shape = rowShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    MaodouDesign.Stroke.hairline,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = MaodouDesign.Spacing.lg)
                                    .clip(rowShape)
                            ) {
                                Column {
                                    ContactItem(
                                        user = user,
                                        onClick = { onOpenContactChat(user) },
                                        onLongClick = { onLongClickContact(user) }
                                    )
                                    if (index < users.lastIndex) {
                                        HorizontalDivider(
                                            thickness = MaodouDesign.Stroke.hairline,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                        modifier = Modifier.padding(start = MaodouDesign.Size.listIndent)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "contacts_footer", contentType = "footer") {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.lg))
                }
            }
        }

    }
}

/** 字母分组条探针：字号/段高守卫用（`ContactsTypographyTest`）。 */
internal const val ContactsLetterHeaderTestTag = "contactsLetterHeader"

/**
 * 字母分组条（第 18 轮从 `stickyHeader` 内联提出，便于按 TG `LetterSectionCell` 量段高）。
 */
@Composable
internal fun ContactsLetterHeader(letter: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.contactsLetterSectionHeight)
            .testTag(ContactsLetterHeaderTestTag)
            .background(MaterialTheme.colorScheme.background)
            .padding(
                start = MaodouDesign.Spacing.sectionGap,
                end = MaodouDesign.Spacing.lg
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            letter,
            style = ContactsLetterStyle,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
