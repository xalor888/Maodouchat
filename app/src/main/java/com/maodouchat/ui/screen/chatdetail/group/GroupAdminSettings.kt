package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.maodouchat.R
import com.maodouchat.domain.groups.GroupMemberLimitPolicy
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/** 成员上限行：群主/管理员可点开编辑，其他成员只读。 */
@Composable
fun GroupMemberLimitRow(
    memberLimit: Int?,
    defaultLimit: Int,
    canManage: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val effective = memberLimit ?: defaultLimit
    val value = if (memberLimit == null) {
        stringResource(R.string.group_member_limit_default_value, effective)
    } else {
        stringResource(R.string.group_member_limit_value, effective, defaultLimit)
    }
    Row(
        modifier = Modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
                .clickable(enabled = canManage && enabled, onClick = onClick)
                .padding(
                    horizontal = MaodouDesign.Group.itemHorizontal,
                    vertical = MaodouDesign.Group.itemVertical,
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Group.itemSubtitleGap)) {
                Text(
                    stringResource(R.string.group_member_limit),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(
                        R.string.group_member_limit_hint,
                        GroupMemberLimitPolicy.MIN,
                        GroupMemberLimitPolicy.upperBound(defaultLimit),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (canManage) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MaodouDesign.Group.itemEndIcon),
                )
            }
    }
}

/** owner-only 危险操作入口。 */
@Composable
fun GroupDissolveRow(enabled: Boolean, onClick: () -> Unit) {
    Text(
        text = stringResource(R.string.group_dissolve),
        style = MaterialTheme.typography.titleMedium,
        color = LocalChatPalette.current.unreadRed,
        modifier = Modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = MaodouDesign.Group.itemHorizontal,
                vertical = MaodouDesign.Group.itemVertical,
            ),
    )
}

@Composable
fun GroupMemberLimitDialog(
    currentLimit: Int?,
    defaultLimit: Int,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    val upperBound = GroupMemberLimitPolicy.upperBound(defaultLimit)
    var raw by rememberSaveable { mutableStateOf((currentLimit ?: upperBound).toString()) }
    val parsed = GroupMemberLimitPolicy.parse(raw, defaultLimit)
    val showError = parsed.error == GroupMemberLimitPolicy.Error.OUT_OF_RANGE ||
        parsed.error == GroupMemberLimitPolicy.Error.NOT_A_NUMBER
    MaodouDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = stringResource(R.string.group_member_limit_dialog_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                TextField(
                    value = raw,
                    onValueChange = { input -> raw = input.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    enabled = !saving,
                    isError = showError,
                    label = { Text(stringResource(R.string.group_member_limit_input_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = groupTextFieldColors(),
                    shape = MaodouDesign.DesignShapes.chip,
                )
                Text(
                    stringResource(R.string.group_member_limit_hint, GroupMemberLimitPolicy.MIN, upperBound),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textHint,
                )
                if (showError) {
                    Text(
                        stringResource(R.string.group_member_limit_invalid, GroupMemberLimitPolicy.MIN, upperBound),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.unreadRed,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsed.limit?.let(onSave) },
                enabled = parsed.limit != null && !saving,
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
fun GroupDissolveConfirmDialog(saving: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    MaodouDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = stringResource(R.string.group_dissolve_title),
        message = stringResource(R.string.group_dissolve_message),
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !saving) {
                Text(stringResource(R.string.group_dissolve_confirm_action), color = LocalChatPalette.current.unreadRed)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** 解散成功是一次性导航信号：状态为 true 时立即回到会话列表。 */
@Composable
fun GroupDissolveCompletionEffect(dissolved: Boolean, onDissolved: () -> Unit) {
    LaunchedEffect(dissolved) {
        if (dissolved) onDissolved()
    }
}
