package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import com.maodouchat.R
import com.maodouchat.ui.component.ZoomableAsyncImage
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.screen.chatdetail.GroupDetailViewModel
import com.maodouchat.domain.groups.GroupMemberUi
import com.maodouchat.domain.groups.GroupMutePolicy
import com.maodouchat.domain.groups.GroupMutationFeedbackKind
import com.maodouchat.domain.groups.GroupMutePresetLabelKind
import com.maodouchat.domain.groups.groupMutePresetLabelKind
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.domain.groups.GroupDetailUiState
import com.maodouchat.domain.groups.OwnedBotUi
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun GroupAvatarPreview(avatarUrl: String, groupName: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(onClick = onDismiss)
        ) {
            ZoomableAsyncImage(
                model = avatarUrl,
                contentDescription = groupName,
                modifier = Modifier.fillMaxSize(),
                onSingleTap = onDismiss
            )
        }
    }
}

@Composable
fun GroupDetailFeedbackDialog(state: GroupDetailUiState, viewModel: GroupDetailViewModel) {
    val originalBody = state.message ?: return
    val fallbackBody = stringResource(
        if (state.feedback == null) R.string.group_detail_notice else R.string.error_operation_failed
    )
    val body = UserFacingErrorPolicy.sanitizeDisplayedCopy(originalBody, fallbackBody)
    val feedback = state.feedback
    val isError = feedback != null && feedback.kind != GroupMutationFeedbackKind.SUCCESS
    val showSecondaryDismiss = isError && (feedback.canRetry || feedback.shouldReload)
    MaodouDialog(
        onDismissRequest = viewModel::consumeMessage,
        title = stringResource(if (isError) R.string.group_detail_error_title else R.string.group_detail_notice),
        message = body,
        confirmButton = {
            when {
                feedback?.canRetry == true -> TextButton(
                    onClick = viewModel::retryLastMutation,
                    enabled = !state.isUpdating && !state.isLoading && !state.isUploadingAvatar && !state.isLoadingInvite
                ) { Text(stringResource(R.string.group_detail_retry_action)) }
                feedback?.shouldReload == true -> TextButton(
                    onClick = viewModel::dismissFeedbackAndReload,
                    enabled = !state.isLoading
                ) { Text(stringResource(R.string.group_detail_reload_action)) }
                else -> TextButton(onClick = viewModel::consumeMessage) {
                    Text(stringResource(R.string.chat_acknowledge))
                }
            }
        },
        dismissButton = if (showSecondaryDismiss) {
            { TextButton(onClick = viewModel::consumeMessage) { Text(stringResource(R.string.common_cancel)) } }
        } else {
            null
        }
    )
}

@Composable
fun MuteMemberDialog(
    member: GroupMemberUi,
    onDismiss: () -> Unit,
    onMuteUntil: (Long) -> Unit
) {
    val now = System.currentTimeMillis()
    val choices = GroupMutePolicy.presets.map { preset ->
        val label = stringResource(
            when (groupMutePresetLabelKind(preset)) {
                GroupMutePresetLabelKind.MINUTES_5 -> R.string.group_detail_mute_5_minutes
                GroupMutePresetLabelKind.MINUTES_10 -> R.string.group_detail_mute_10_minutes
                GroupMutePresetLabelKind.MINUTES_30 -> R.string.group_detail_mute_30_minutes
                GroupMutePresetLabelKind.HOUR_1 -> R.string.group_detail_mute_1_hour
                GroupMutePresetLabelKind.HOURS_2 -> R.string.group_detail_mute_2_hours
                GroupMutePresetLabelKind.HOURS_3 -> R.string.group_detail_mute_3_hours
                GroupMutePresetLabelKind.HOURS_6 -> R.string.group_detail_mute_6_hours
                GroupMutePresetLabelKind.HOURS_8 -> R.string.group_detail_mute_8_hours
                GroupMutePresetLabelKind.DAY_1 -> R.string.group_detail_mute_1_day
                GroupMutePresetLabelKind.DAYS_7 -> R.string.group_detail_mute_7_days
                GroupMutePresetLabelKind.DAYS_30 -> R.string.group_detail_mute_30_days
            }
        )
        label to preset
    }
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_detail_set_mute),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                Text(member.displayName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                if (GroupMutePolicy.isActiveMute(member.mutedUntil, now)) {
                    Text(
                        stringResource(R.string.group_detail_current_mute_until, formatMuteTime(member.mutedUntil)),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary
                    )
                }
                choices.forEach { (label, preset) ->
                    TextButton(
                        onClick = { onMuteUntil(GroupMutePolicy.mutedUntil(now, preset)) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(label, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (GroupMutePolicy.isActiveMute(member.mutedUntil, now)) {
                    TextButton(
                        onClick = { onMuteUntil(GroupMutePolicy.clearMuteUntil()) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.group_detail_unmute), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
fun SetTitleDialog(
    member: GroupMemberUi,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var titleDraft by rememberSaveable { mutableStateOf(member.title.orEmpty()) }
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_detail_set_title),
        content = {
            TextField(
                value = titleDraft,
                onValueChange = { titleDraft = it.take(50) },
                singleLine = true,
                label = { Text(stringResource(R.string.group_detail_member_title)) },
                modifier = Modifier.fillMaxWidth(),
                colors = groupTextFieldColors()
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(titleDraft) }) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
fun RemoveMemberDialog(
    member: GroupMemberUi,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_detail_remove_member),
        message = stringResource(R.string.group_detail_remove_confirm, member.displayName),
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.chat_remove), color = LocalChatPalette.current.unreadRed)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
fun TransferOwnershipDialog(
    member: GroupMemberUi,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_detail_transfer_owner),
        message = stringResource(R.string.group_detail_transfer_confirm, member.displayName),
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.group_detail_transfer_confirm_action), color = LocalChatPalette.current.unreadRed)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
fun MuteAllConfirmDialog(
    onDismiss: () -> Unit,
    onClearMuteAll: () -> Unit,
    onMuteAll24h: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_detail_mute_all_title),
        message = stringResource(R.string.group_detail_mute_all_confirm),
        confirmButton = {
            Row {
                TextButton(onClick = onClearMuteAll) {
                    Text(stringResource(R.string.group_detail_mute_all_clear), color = MaterialTheme.colorScheme.onSurface)
                }
                TextButton(onClick = onMuteAll24h) {
                    Text(stringResource(R.string.group_detail_mute_all), color = LocalChatPalette.current.unreadRed)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
            }
        }
    )
}

@Composable
fun BotPickerDialog(
    ownedBots: List<OwnedBotUi>,
    isInvitingBot: Boolean,
    onDismiss: () -> Unit,
    onInviteBot: (String) -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.group_play_invite_bot_title),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                if (ownedBots.isEmpty()) {
                    Text(stringResource(R.string.group_play_invite_bot_empty))
                } else {
                    ownedBots.forEach { bot ->
                        TextButton(
                            onClick = { onInviteBot(bot.id) },
                            enabled = !isInvitingBot,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "${bot.name}  @${bot.username}",
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}
