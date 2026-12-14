package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette

/** 通知中心顶栏：标题 + 未读数 + 全部已读/全部清除。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterTopBar(
    onBack: () -> Unit,
    unreadCount: Int,
    hasItems: Boolean,
    onMarkAllRead: () -> Unit,
    onClearAll: () -> Unit
) {
    TopAppBar(
        title = {
            Column {
                Text(stringResource(R.string.notif_center_title), modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                if (unreadCount > 0) {
                    Text(
                        pluralStringResource(R.plurals.notif_center_unread_count, unreadCount, unreadCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.onSurface)
            }
        },
        actions = {
            IconButton(onClick = onMarkAllRead, enabled = unreadCount > 0) {
                Icon(Icons.Outlined.DoneAll, contentDescription = stringResource(R.string.notif_center_mark_all_read), tint = if (unreadCount > 0) MaterialTheme.colorScheme.onSurface else LocalChatPalette.current.textHint)
            }
            IconButton(onClick = onClearAll, enabled = hasItems) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.notif_center_clear_all), tint = if (hasItems) MaterialTheme.colorScheme.onSurface else LocalChatPalette.current.textHint)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
    )
}
