package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouLeadingIconTile
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.unit.dp

/**
 * 2x2 Material 3 quick-actions card grid on Contacts screen:
 * New Group, Add Contact, Scan QR, My QR Code.
 */
@Composable
internal fun ContactsQuickActionsGrid(
    onAddContact: () -> Unit,
    onNewGroup: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenMyQrCode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Elevation.floating),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.smallGap)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.smallGap)
        ) {
            QuickActionTile(
                icon = Icons.Filled.GroupAdd,
                label = stringResource(R.string.contacts_new_group),
                emphasized = true,
                onClick = onNewGroup,
                modifier = Modifier.weight(1f)
            )
            QuickActionTile(
                icon = Icons.Outlined.PersonAdd,
                label = stringResource(R.string.contacts_add_contact),
                emphasized = false,
                onClick = onAddContact,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.smallGap)
        ) {
            QuickActionTile(
                icon = Icons.Outlined.QrCodeScanner,
                label = stringResource(R.string.contacts_scan),
                emphasized = false,
                onClick = onOpenScan,
                modifier = Modifier.weight(1f)
            )
            QuickActionTile(
                icon = Icons.Outlined.QrCode2,
                label = stringResource(R.string.profile_my_qr),
                emphasized = false,
                onClick = onOpenMyQrCode,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val iconBg = if (emphasized) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val iconTint = if (emphasized) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.card),
        color = containerColor,
        border = BorderStroke(
            MaodouDesign.Stroke.hairlineBorder,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = modifier
        .defaultMinSize(minHeight = MaodouDesign.Size.composerCardMinHeight)
            .clip(RoundedCornerShape(MaodouDesign.Radius.card))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 图标块复用设置页同款的 MaodouLeadingIconTile：圆角方块 + 主色淡底，
            // 尺寸（32dp 底 / 18dp 图标）与设置页列表行完全一致。
            MaodouLeadingIconTile(
                icon = icon,
                tint = iconTint,
                containerColor = iconBg,
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun ContactsSectionHeaderRow(
    title: String,
    count: Int = 0,
    showBatchActions: Boolean = false,
    busy: Boolean = false,
    onAcceptAll: (() -> Unit)? = null,
    onRejectAll: (() -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = MaodouDesign.Spacing.lg, end = MaodouDesign.Spacing.smallGap, top = MaodouDesign.Spacing.compact, bottom = MaodouDesign.Spacing.tinyGap)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
        )
        if (count > 0 && !showBatchActions) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.smallGap, vertical = MaodouDesign.Spacing.xxs)
                )
            }
        }
        if (showBatchActions && onAcceptAll != null && onRejectAll != null) {
            MaodouButton(
                onClick = onAcceptAll,
                enabled = !busy,
                style = MaodouButtonStyle.Text,
                contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(
                    stringResource(R.string.contacts_friend_accept_all),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            MaodouButton(
                onClick = onRejectAll,
                enabled = !busy,
                style = MaodouButtonStyle.Text,
                contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(
                    stringResource(R.string.contacts_friend_reject_all),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
