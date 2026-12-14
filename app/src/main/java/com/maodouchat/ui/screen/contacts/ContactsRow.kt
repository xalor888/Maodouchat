package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.localizedCustomStatusLabel
import com.maodouchat.ui.theme.MaodouDesign

internal const val ContactRowTestTag = "contactRow"
internal const val ContactRowDividerTestTag = "contactRowDivider"

/**
 * 通讯录联系人行：48dp 圆形头像 + 16sp 主标题 + 13sp 副标题 + 行高 68dp，
 * 右侧「发消息 / 通话」快捷图标；分隔线缩进到头像后（16 + 48 + 12 = 76dp）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactItem(
    user: User,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onOpenChat: (() -> Unit)? = null,
    onVoiceCall: (() -> Unit)? = null,
) {
        Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.contactListRowHeight)
            .testTag(ContactRowTestTag)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = MaodouDesign.Spacing.lg)
    ) {
        Avatar(
            name = user.displayName,
            avatarUrl = user.avatar,
            size = AvatarSize.CONTACT_ROW,
            isOnline = user.isOnline
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                user.displayName,
                style = ContactsNameStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val onlineLabel = stringResource(R.string.contacts_online)
            val customStatus = if (user.status.isNotBlank()) localizedCustomStatusLabel(user.status) else ""
            val subtitle = when {
                !user.nickname.isNullOrBlank() && user.nickname != user.name -> user.name
                user.isOnline -> onlineLabel
                customStatus.isNotBlank() && customStatus != onlineLabel -> customStatus
                else -> stringResource(R.string.contacts_offline)
            }
            Text(
                subtitle,
                style = ContactsSubtitleStyle,
                color = if (user.isOnline && user.nickname.isNullOrBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onOpenChat != null) {
            ContactQuickAction(
                icon = Icons.Outlined.ChatBubbleOutline,
                label = stringResource(R.string.contacts_quick_message),
                onClick = onOpenChat
            )
        }
        if (onVoiceCall != null) {
            ContactQuickAction(
                icon = Icons.Outlined.Call,
                label = stringResource(R.string.contacts_quick_call),
                onClick = onVoiceCall
            )
        }
    }
}

/** 联系人行分隔线：缩进到头像后（16 + 48 + 12 = 76dp）。 */
@Composable
internal fun ContactDivider() {
    HorizontalDivider(
        thickness = MaodouDesign.Stroke.hairline,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        modifier = Modifier
            .padding(start = MaodouDesign.Spacing.chatRowDividerStart)
            .testTag(ContactRowDividerTestTag)
    )
}

@Composable
private fun ContactQuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(MaodouDesign.Size.minTouchTarget)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
        )
    }
}
