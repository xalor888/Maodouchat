package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.NotificationCenterItem
import com.maodouchat.notification.NotificationPostPermission
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun DayHeader(dayTitle: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
            .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(dayTitle, style = MaterialTheme.typography.labelMedium, color = LocalChatPalette.current.textSecondary, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun NotificationPermissionBanner() {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.sm),
    ) {
        Row(
            modifier = Modifier.padding(MaodouDesign.Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.notifications_enable_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    stringResource(R.string.notifications_enable_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
                )
            }
            TextButton(
                onClick = {
                    runCatching { context.startActivity(NotificationPostPermission.systemSettingsIntent(context)) }
                },
            ) {
                Text(stringResource(R.string.settings_notifications))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationRow(
    item: NotificationCenterItem,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    // 搜索关键词高亮
    highlightQuery: String = ""
) {
    val (icon, accent) = iconForType(item)
    val dismissState = rememberSwipeToDismissBoxState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // confirmValueChange 已废弃：改为观察落点状态。删除是内存同步操作，条目随即
    // 从列表消失；reset() 只是回退，防止仓库拒绝删除时留下一条隐形的滑出条目。
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            currentOnDismiss()
            dismissState.reset()
        }
    }
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    Icons.Outlined.DeleteSweep,
                    contentDescription = stringResource(R.string.common_delete),
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 未读行用淡主色背景区分（此前两分支相同 → 视觉高亮失效）
                .background(if (item.read) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer)
                .then(
                    if (onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    else Modifier.clickable(onClick = onClick)
                )
                .padding(horizontal = MaodouDesign.Spacing.screenHorizontal, vertical = MaodouDesign.Spacing.md),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
        .size(MaodouDesign.Size.composerButton)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f))
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(MaodouDesign.Size.iconAction))
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        // 搜索时标题高亮匹配关键词（无搜索时原样渲染）
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(item.title)
                        else highlightedText(item.title, highlightQuery),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (item.read) FontWeight.Normal else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.count > 1) {
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(MaodouDesign.DesignShapes.chip)
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xxs)
                        ) {
                            Text("${item.count}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        notifRelativeTime(item.updatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint
                    )
                }
                item.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.dense))
                    Text(
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(it)
                        else highlightedText(it, highlightQuery),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalChatPalette.current.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                item.preview?.takeIf { it.isNotBlank() }?.let {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.dense))
                    Text(
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(it)
                        else highlightedText(it, highlightQuery),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textHint,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!item.read) {
                Box(modifier = Modifier.padding(top = MaodouDesign.Spacing.sm, start = MaodouDesign.Spacing.tight).size(MaodouDesign.Spacing.sm).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            Spacer(modifier = Modifier.width(0.dp))
            // MD3 最小触达 48dp：此前 28dp，删除图标周围的点击会落到整行（误进会话）。
            IconButton(onClick = onDismiss, modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.common_delete), tint = LocalChatPalette.current.textHint, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
            }
        }
    }
}

@Composable
internal fun EmptyNotificationCenter(modifier: Modifier, onBack: (() -> Unit)? = null) {
    MaodouEmptyState(
        modifier = modifier,
        title = stringResource(R.string.notif_center_empty_title),
        message = stringResource(R.string.notif_center_empty_subtitle).takeIf { it.isNotBlank() },
        icon = {
            Icon(
                Icons.Outlined.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconLarge),
            )
        },
        action = {
            if (onBack != null) {
                MaodouButton(
                    onClick = onBack,
                    style = MaodouButtonStyle.Text,
                ) {
                    Text(stringResource(R.string.notif_center_empty_action), color = MaterialTheme.colorScheme.primary)
                }
            }
        },
    )
}
