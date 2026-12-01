package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatFolder
import com.maodouchat.domain.conversation.ChatFolderPolicy
import com.maodouchat.domain.conversation.ChatFolderStripPolicy
import com.maodouchat.domain.conversation.UnreadBadgePolicy
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChatFolderStrip(
    folders: List<ChatFolder>,
    selectedFolderId: String?,
    secretChatCount: Int,
    lockedChatCount: Int,
    unreadInFolder: (String) -> Int,
    onSelectFolder: (String?) -> Unit,
    onManage: () -> Unit,
    onCreate: () -> Unit
) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = MaodouDesign.Spacing.md, end = MaodouDesign.Spacing.xs, top = MaodouDesign.Spacing.xxs, bottom = MaodouDesign.Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
        ) {
            FolderChip(stringResource(R.string.chat_folder_all), selectedFolderId.isNullOrBlank(), 0) {
                onSelectFolder(null)
            }
            FolderChip(
                stringResource(R.string.chat_folder_unread),
                selectedFolderId == ChatFolderPolicy.SYSTEM_UNREAD_ID,
                unreadInFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID)
            ) { onSelectFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID) }
            FolderChip(
                stringResource(R.string.chat_folder_groups),
                selectedFolderId == ChatFolderPolicy.SYSTEM_GROUPS_ID,
                unreadInFolder(ChatFolderPolicy.SYSTEM_GROUPS_ID)
            ) { onSelectFolder(ChatFolderPolicy.SYSTEM_GROUPS_ID) }
            FolderChip(
                stringResource(R.string.chat_folder_direct),
                selectedFolderId == ChatFolderPolicy.SYSTEM_DIRECT_ID,
                unreadInFolder(ChatFolderPolicy.SYSTEM_DIRECT_ID)
            ) { onSelectFolder(ChatFolderPolicy.SYSTEM_DIRECT_ID) }
            if (ChatFolderStripPolicy.showSecretChip(secretChatCount, selectedFolderId)) {
                FolderChip(
                    stringResource(R.string.chat_folder_secret),
                    selectedFolderId == ChatFolderPolicy.SYSTEM_SECRET_ID,
                    secretChatCount
                ) { onSelectFolder(ChatFolderPolicy.SYSTEM_SECRET_ID) }
            }
            if (ChatFolderStripPolicy.showLockedChip(lockedChatCount, selectedFolderId)) {
                FolderChip(
                    stringResource(R.string.chat_folder_locked),
                    selectedFolderId == ChatFolderPolicy.SYSTEM_LOCKED_ID,
                    lockedChatCount
                ) { onSelectFolder(ChatFolderPolicy.SYSTEM_LOCKED_ID) }
            }
            folders.forEach { folder ->
                FolderChip(folder.name, selectedFolderId == folder.id, unreadInFolder(folder.id)) {
                    onSelectFolder(folder.id)
                }
            }
        }
        Spacer(Modifier.width(MaodouDesign.Spacing.xs))
        IconButton(
            onClick = onCreate,
            modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)
        ) {
            Icon(
                imageVector = Icons.Outlined.CreateNewFolder,
                contentDescription = stringResource(R.string.chat_folder_create),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconMedium)
            )
        }
        IconButton(
            onClick = onManage,
            modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = stringResource(R.string.chat_folder_manage),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconMedium)
            )
        }
    }
}

@Composable
internal fun FolderChip(label: String, selected: Boolean, badge: Int, onClick: () -> Unit) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        label = "folderContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "folderContent"
    )
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .clip(MaodouDesign.DesignShapes.pill)
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaodouDesign.DesignShapes.pill,
            color = containerColor,
            border = BorderStroke(
        width = if (selected) MaodouDesign.Stroke.bubbleBorder else MaodouDesign.Stroke.hairlineBorder,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                }
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = contentColor
                )
                if (badge > 0) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.tight))
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    ) {
                        Box(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Stroke.bubbleBorder),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = UnreadBadgePolicy.format(badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
