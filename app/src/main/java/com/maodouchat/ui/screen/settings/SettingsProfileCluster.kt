package com.maodouchat.ui.screen.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouDimens

@Composable
internal fun ProfileCard(
    name: String,
    userId: String,
    avatarUrl: String?,
    status: String = "",
    username: String? = null,
    isEditing: Boolean,
    editName: String,
    isUploading: Boolean,
    isSaving: Boolean,
    onEditNameChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onChangeAvatar: () -> Unit,
    onRemoveAvatar: () -> Unit,
    onOpenMyQr: () -> Unit = {},
    onEditStatus: () -> Unit = {},
    onSetUsername: () -> Unit = {},
    onOpenProfile: (() -> Unit)? = null,
) {
    var showAvatarMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current

    MaodouListCard(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
        showDividers = false,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isEditing) { onStartEdit() }
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.lg),
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = MaodouDesign.Size.minTouchTarget, minHeight = MaodouDesign.Size.minTouchTarget)
                    .clickable(enabled = !isUploading) { showAvatarMenu = true },
            ) {
                Box(
                    modifier = Modifier
                        .border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clip(CircleShape)
                ) {
                    Avatar(name = name, avatarUrl = avatarUrl, size = AvatarSize.LG)
                }
                if (isUploading) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(MaodouDesign.Size.iconLarge)
                            .align(Alignment.Center),
                        strokeWidth = MaodouDesign.Stroke.emphasis,
                    )
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(MaodouDesign.Size.iconMedium)
                            .align(Alignment.BottomEnd)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    ) {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = stringResource(R.string.profile_change_avatar),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator),
                        )
                    }
                }
                DropdownMenu(expanded = showAvatarMenu, onDismissRequest = { showAvatarMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.profile_change_avatar)) },
                        leadingIcon = { Icon(Icons.Outlined.CameraAlt, contentDescription = null) },
                        onClick = {
                            showAvatarMenu = false
                            onChangeAvatar()
                        }
                    )
                    if (!avatarUrl.isNullOrBlank()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.profile_remove_avatar), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showAvatarMenu = false
                                onRemoveAvatar()
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.lg))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs)) {
                if (isEditing) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { if (it.length <= 30) onEditNameChange(it) },
                        singleLine = true,
                        shape = RoundedCornerShape(MaodouDimens.SmallRadius),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = LocalChatPalette.current.chatInputBackground,
                            unfocusedContainerColor = LocalChatPalette.current.chatInputBackground,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = LocalChatPalette.current.chatInputBorder,
                            cursorColor = MaterialTheme.colorScheme.primary,
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                        ),
                        supportingText = {
                            Text(
                                "${editName.length}/30",
                                color = if (editName.length > 25) MaterialTheme.colorScheme.error else LocalChatPalette.current.textSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    Row {
                        TextButton(onClick = onSaveEdit, enabled = !isSaving) {
                            if (isSaving) {
                                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.emphasis, color = MaterialTheme.colorScheme.primary)
                            } else {
                                Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                            }
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            Text(if (isSaving) stringResource(R.string.profile_saving) else stringResource(R.string.common_save), color = MaterialTheme.colorScheme.primary)
                        }
                        TextButton(onClick = onCancelEdit, enabled = !isSaving) {
                            Icon(Icons.Outlined.Close, null, tint = LocalChatPalette.current.textSecondary, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                        }
                    }
                } else {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val idCopiedMsg = stringResource(R.string.profile_id_copied)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                            // 始终可点：clickable(enabled = false) 不带 OnClick 语义，
                            // 语义审计会把这行算成「不可点击节点」，TalkBack 也读不到复制动作。
                            // userId 为空时点按不复制（展示的仍是占位符「—」）。
                            .clickable {
                                if (userId.isNotBlank()) {
                                    SensitiveClipboard.copyNonSensitive(
                                        context = context,
                                        label = idCopiedMsg,
                                        text = userId,
                                        reason = SensitiveClipboard.NonSensitiveReason.ACCOUNT_ID,
                                    )
                                    Toast.makeText(context, idCopiedMsg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = MaodouDesign.Spacing.sm),
                    ) {
                        Text(
                            text = stringResource(R.string.profile_maodou_id, userId.ifBlank { "—" }),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalChatPalette.current.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.profile_id_copy),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                            .clickable { onSetUsername() },
                    ) {
                        val uname = username?.let { "@$it" } ?: stringResource(R.string.settings_set_username)
                        Text(
                            text = uname,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (username != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (username == null) {
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.settings_set_username),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator),
                            )
                        }
                    }
                    val statusLabel = com.maodouchat.ui.component.localizedCustomStatusLabel(status)
                        .ifBlank { stringResource(R.string.status_empty_placeholder) }
                    MaodouStatusChip(
                        text = statusLabel,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (status.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                            .clickable { onEditStatus() },
                    )
                }
            }

            if (!isEditing) {
                IconButton(onClick = onOpenMyQr) {
                    Icon(
                        Icons.Outlined.QrCode,
                        contentDescription = stringResource(R.string.profile_my_qr),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconAction),
                    )
                }
                if (onOpenProfile != null) {
                    IconButton(onClick = onOpenProfile) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowForwardIos,
                            contentDescription = stringResource(R.string.profile_screen_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                        )
                    }
                } else {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowForwardIos,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator),
                    )
                }
            }
        }
    }
}
