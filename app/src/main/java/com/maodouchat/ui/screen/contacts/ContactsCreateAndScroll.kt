package com.maodouchat.ui.screen.contacts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 通讯录联系人行（新建群 / 新建频道弹窗已拆到 ContactsCreateDialogs.kt，纯搬移）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContactItem(user: User, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "contactPressScale"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.tight)
    ) {
        Avatar(name = user.displayName, avatarUrl = user.avatar, size = AvatarSize.CONTACT_ROW, isOnline = user.isOnline)
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                user.displayName,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = when {
                !user.nickname.isNullOrBlank() && user.nickname != user.name -> user.name
                user.isOnline -> stringResource(R.string.contacts_online)
                user.status.isNotBlank() && com.maodouchat.ui.component.localizedCustomStatusLabel(user.status) != stringResource(R.string.contacts_online) -> com.maodouchat.ui.component.localizedCustomStatusLabel(user.status)
                else -> stringResource(R.string.contacts_offline)
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = if (user.isOnline && user.nickname.isNullOrBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
