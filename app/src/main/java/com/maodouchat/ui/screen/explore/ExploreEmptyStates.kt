package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 发现页空态图标。
 *
 * 与会话列表 / 设置页空态同一套：单色图标 + `onSurfaceVariant`，尺寸走 [MaodouDesign.Size.iconLarge]。
 */
@Composable
internal fun ExploreEmptyStateIcon(type: EmptyStateType) {
    val vector = when (type) {
        EmptyStateType.CHAT_LIST -> Icons.Outlined.ChatBubbleOutline
        EmptyStateType.SEARCH -> Icons.Outlined.SearchOff
        EmptyStateType.CONTACTS -> Icons.Outlined.Inbox
        EmptyStateType.MOMENTS -> Icons.Outlined.Inbox
        EmptyStateType.NETWORK_ERROR -> Icons.Outlined.WifiOff
        EmptyStateType.GENERIC -> Icons.Outlined.ErrorOutline
    }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(MaodouDesign.Size.iconLarge),
    )
}
