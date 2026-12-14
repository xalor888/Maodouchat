package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.component.mochi.MaodouLeadingIconTile
import com.maodouchat.ui.theme.MaodouDesign

internal const val ContactsSearchEntryTestTag = "contactsSearchEntry"
internal const val ContactsFriendRequestBadgeTestTag = "contactsFriendRequestBadge"
internal const val ContactsMyQrCardTestTag = "contactsMyQrCard"

/** 搜索入口（折叠态）：点击展开成完整 SearchBar。 */
@Composable
internal fun ContactsSearchEntry(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(MaodouDesign.Radius.sheet)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            MaodouDesign.Stroke.hairline,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.buttonHeight)
            .clip(shape)
            .testTag(ContactsSearchEntryTestTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.rowGutter)
        ) {
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact)
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Text(
                stringResource(R.string.contacts_search_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 顶部搜索区：折叠入口 / 展开输入框 + 在线筛选 chip。 */
@Composable
internal fun ContactsSearchSection(
    expanded: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onExpand: () -> Unit,
    focusRequester: FocusRequester,
    showOnlineFilter: Boolean,
    onlineOnly: Boolean,
    onToggleOnlineOnly: () -> Unit,
) {
    val horizontal = MaodouDesign.Spacing.lg
    if (expanded) {
        SearchBar(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.contacts_search_placeholder),
            focusRequester = focusRequester,
            modifier = Modifier.padding(horizontal = horizontal, vertical = MaodouDesign.Spacing.sm)
        )
    } else {
        ContactsSearchEntry(
            onClick = onExpand,
            modifier = Modifier.padding(horizontal = horizontal, vertical = MaodouDesign.Spacing.sm)
        )
    }
    if (showOnlineFilter) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontal)
        ) {
            FilterChip(
                selected = onlineOnly,
                onClick = onToggleOnlineOnly,
                label = { Text(stringResource(R.string.contacts_filter_online_only)) }
            )
        }
    }
}

/** 顶部入口卡片行：好友请求（数字徽标）+ 我的二维码卡片。 */
@Composable
internal fun ContactsTopEntries(
    pendingRequestCount: Int,
    onOpenRequests: () -> Unit,
    onOpenMyQrCode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        if (pendingRequestCount > 0) {
            Surface(
                shape = RoundedCornerShape(MaodouDesign.Radius.card),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    MaodouDesign.Stroke.hairlineBorder,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MaodouDesign.Size.composerCardMinHeight)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.card))
                    .clickable(onClick = onOpenRequests)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact)
                ) {
                    MaodouLeadingIconTile(
                        icon = Icons.Outlined.PersonAdd,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                    Text(
                        stringResource(R.string.contacts_friend_requests_incoming),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Text(
                            text = pendingRequestCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .testTag(ContactsFriendRequestBadgeTestTag)
                                .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xxs)
                        )
                    }
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForwardIos,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall)
                    )
                }
            }
        }
        ContactsMyQrCard(onClick = onOpenMyQrCode)
    }
}

@Composable
internal fun ContactsMyQrCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            MaodouDesign.Stroke.hairlineBorder,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MaodouDesign.Size.composerCardMinHeight)
            .clip(RoundedCornerShape(MaodouDesign.Radius.card))
            .testTag(ContactsMyQrCardTestTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact)
        ) {
            MaodouLeadingIconTile(
                icon = Icons.Outlined.QrCode2,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.profile_my_qr),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.contacts_my_qr_card_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.AutoMirrored.Outlined.ArrowForwardIos,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconSmall)
            )
        }
    }
}

/** 紧凑三入口：新建群聊 / 添加联系人 / 扫一扫。 */
@Composable
internal fun ContactsQuickActionRow(
    onAddContact: () -> Unit,
    onNewGroup: () -> Unit,
    onOpenScan: () -> Unit,
    modifier: Modifier = Modifier,
    onlyNewGroup: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        ContactQuickActionTile(
            icon = Icons.Outlined.GroupAdd,
            label = stringResource(R.string.contacts_new_group),
            onClick = onNewGroup,
            modifier = Modifier.weight(1f)
        )
        if (onlyNewGroup) return@Row
        ContactQuickActionTile(
            icon = Icons.Outlined.PersonAdd,
            label = stringResource(R.string.contacts_add_contact),
            onClick = onAddContact,
            modifier = Modifier.weight(1f)
        )
        ContactQuickActionTile(
            icon = Icons.Outlined.QrCodeScanner,
            label = stringResource(R.string.contacts_scan),
            onClick = onOpenScan,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ContactQuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.control),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            MaodouDesign.Stroke.hairline,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .clickable(onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.xs, vertical = MaodouDesign.Spacing.sm)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact)
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
