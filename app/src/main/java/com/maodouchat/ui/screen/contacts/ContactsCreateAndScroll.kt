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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.User
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

/** 联系人行头像探针：几何测试用（`ContactRowGeometryTest`）。 */
internal const val ContactRowAvatarTestTag = "contactRowAvatar"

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
            // TG 联系人页 `ui/Adapters/ContactsAdapter.java:478` 给 `UserCell` 调
            // `setCallCellStyle(58)`，`:562` 再按默认的时间排序覆盖成 `setAvatarPadding(7, 1)`：
            // 头像 44×44、左缘 dp(7 + 7) = 14、上缘 dp(6)（`ui/Cells/UserCell.java:490`），
            // 文本列 dp(64 + 7 + 1) = 72（`:250`），行高 dp(56)（`:501`）。
            // 行内几何与 TG 一致；整行因外层卡片 16dp 外边距右移，记为结构差异（见表 2）。
            .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.tight)
    ) {
        Avatar(
            name = user.displayName,
            avatarUrl = user.avatar,
            size = AvatarSize.CONTACT_ROW,
            isOnline = user.isOnline,
            modifier = Modifier.testTag(ContactRowAvatarTestTag)
        )
        // 头像右缘 14 + 44 = 58，TG 文本列 72，间距 14dp。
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
