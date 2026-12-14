package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.DeviceInfoDto
import com.maodouchat.domain.contacts.AccountDeviceFingerprintPolicy
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.theme.Error
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnlineGreen

@Composable
internal fun DeviceRow(
    device: DeviceInfoDto,
    currentDeviceId: Int,
    isRemoving: Boolean,
    isRenaming: Boolean,
    isConfirming: Boolean,
    isMutationInProgress: Boolean,
    canConfirm: Boolean,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    onConfirm: () -> Unit
) {
    val isCurrent = device.isCurrent || device.deviceId == currentDeviceId
    val isPending = device.status == "PENDING"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Smartphone,
                contentDescription = null,
                tint = if (isCurrent) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary,
                modifier = Modifier.size(MaodouDesign.Size.iconAction),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                    Text(
                        if (device.deviceName.isBlank()) stringResource(R.string.account_device_fallback, device.deviceId) else device.deviceName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isCurrent) {
                        MaodouStatusChip(
                            text = stringResource(R.string.account_current_device),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (isPending) {
                        MaodouStatusChip(
                            text = stringResource(R.string.account_pending_device),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
                Text(
                    stringResource(
                        R.string.account_device_fingerprint,
                        device.deviceId,
                        AccountDeviceFingerprintPolicy.identityKeyHead(device.identityKey),
                        AccountDeviceFingerprintPolicy.identityKeyTail(device.identityKey),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isPending) {
                    Text(
                        if (isCurrent) stringResource(R.string.account_pending_current_hint) else stringResource(R.string.account_pending_other_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onRename, enabled = !isMutationInProgress) {
                if (isRenaming) CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                else Text(stringResource(R.string.account_rename_device), color = MaterialTheme.colorScheme.primary)
            }
            if (isPending && !isCurrent) {
                TextButton(onClick = onConfirm, enabled = canConfirm && !isMutationInProgress) {
                    if (isConfirming) CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                    else Text(stringResource(R.string.account_approve_device), color = MaterialTheme.colorScheme.primary)
                }
            }
            if (!isCurrent) {
                TextButton(onClick = onRemove, enabled = !isMutationInProgress) {
                    if (isRemoving) {
                        CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.error)
                    } else {
                        Text(if (isPending) stringResource(R.string.account_reject) else stringResource(R.string.chat_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SecurityStatusCard(
    e2eeReady: Boolean,
    appLockOn: Boolean,
    confirmedDeviceCount: Int,
    fingerprint: String?
) {
    val accent = if (e2eeReady) OnlineGreen else Error
    MaodouListCard(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
        showDividers = false,
    ) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg)) {
            Text(
                stringResource(R.string.security_center_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.indicatorDot)
                        .background(accent, CircleShape),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    stringResource(if (e2eeReady) R.string.security_e2ee_ready else R.string.security_e2ee_not_ready),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
            Text(
                stringResource(if (e2eeReady) R.string.security_e2ee_hint else R.string.security_e2ee_hint_degraded),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.compact))
            Text(
                stringResource(R.string.security_local_db_encrypted),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            Text(
                stringResource(if (appLockOn) R.string.security_app_lock_on else R.string.security_app_lock_off),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
            val shortFp = AccountDeviceFingerprintPolicy.shortFingerprint(fingerprint)
                ?: stringResource(R.string.security_fingerprint_unavailable)
            Text(
                pluralStringResource(R.plurals.security_devices_confirmed, confirmedDeviceCount, confirmedDeviceCount, shortFp),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
            )
        }
    }
}

@Composable
internal fun SecuritySectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.sectionGap, vertical = MaodouDesign.Spacing.xs),
    )
}

@Composable
internal fun SecurityGroup(content: @Composable () -> Unit) {
    MaodouListCard(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
        showDividers = true,
        content = content,
    )
}

@Composable
internal fun HorizontalDividerLite() {
    androidx.compose.material3.HorizontalDivider(
        thickness = MaodouDesign.Stroke.hairline,
        color = LocalChatPalette.current.chatInputBorder,
        modifier = Modifier.padding(start = MaodouDesign.Spacing.lg),
    )
}

@Composable
internal fun InfoRow(label: String, value: String) {
    MaodouListRow(
        title = label,
        value = value,
        // 设置二级页单行项 50dp：TG `ui/Cells/TextSettingsCell.java:124` 的
        // `setMeasuredDimension(..., dp(50) + needDivider)`。Mochi 行默认 52dp，
        // 这里显式收口（离 64dp 的 TextCheckCell value 行仍有 14dp 余量）。
        modifier = Modifier.height(MaodouDesign.Size.listRowMinHeight),
        chevron = false,
    )
}

@Composable
internal fun ActionRow(label: String, subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    MaodouListRow(
        title = label,
        subtitle = subtitle,
        enabled = enabled,
        chevron = true,
        onClick = onClick,
    )
}
