package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.messaging.BotUi
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun DeveloperBotsIntroSection() {
    Text(
        stringResource(R.string.developer_bots_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
    Text(
        stringResource(R.string.developer_bots_commands_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        stringResource(R.string.developer_bots_commands_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun DeveloperBotCreateCard(
    name: String,
    username: String,
    fieldsEnabled: Boolean,
    createEnabled: Boolean,
    onNameChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onCreate: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                enabled = fieldsEnabled,
                label = { Text(stringResource(R.string.developer_bots_name)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChange,
                enabled = fieldsEnabled,
                label = { Text(stringResource(R.string.developer_bots_username)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                onClick = onCreate,
                enabled = createEnabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.developer_bots_create))
            }
        }
    }
}

@Composable
internal fun DeveloperBotTokenOnceCard(
    token: String,
    onHide: () -> Unit,
    onCopy: (String) -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.developer_bots_token_once),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onHide) {
                    Text(stringResource(R.string.developer_bots_token_hide))
                }
            }
            Text(
                token,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { onCopy(token) }) {
                Text(stringResource(R.string.common_copy))
            }
        }
    }
}

@Composable
internal fun DeveloperBotItemCard(
    bot: BotUi,
    webhookDraft: String,
    actionsEnabled: Boolean,
    webhookFieldEnabled: Boolean,
    onWebhookDraftChange: (String) -> Unit,
    onSaveWebhook: () -> Unit,
    onRotateToken: () -> Unit,
    onToggleEnabled: () -> Unit,
    onDelete: () -> Unit,
    onOpenMiniApp: () -> Unit,
    onOpenChat: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.rowGutter),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        ) {
            Text(bot.name, fontWeight = FontWeight.SemiBold)
            Text("@${bot.username}", style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(R.string.developer_bots_id, bot.id),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                stringResource(R.string.developer_bots_token_prefix, bot.tokenPrefix),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                stringResource(
                    if (bot.enabled) R.string.developer_bots_enabled else R.string.developer_bots_disabled,
                ),
                style = MaterialTheme.typography.labelSmall,
            )
            OutlinedTextField(
                value = webhookDraft,
                onValueChange = onWebhookDraftChange,
                enabled = webhookFieldEnabled,
                label = { Text(stringResource(R.string.developer_bots_webhook_url)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                DeveloperBotActionButton(
                    text = stringResource(R.string.developer_bots_webhook_save),
                    enabled = actionsEnabled,
                    onClick = onSaveWebhook,
                    modifier = Modifier.weight(1f),
                )
                DeveloperBotActionButton(
                    text = stringResource(R.string.developer_bots_rotate_token),
                    enabled = actionsEnabled,
                    onClick = onRotateToken,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            ) {
                DeveloperBotActionButton(
                    text = stringResource(
                        if (bot.enabled) R.string.developer_bots_disable else R.string.developer_bots_enable,
                    ),
                    enabled = actionsEnabled,
                    onClick = onToggleEnabled,
                    modifier = Modifier.weight(1f),
                )
                DeveloperBotActionButton(
                    text = stringResource(R.string.developer_bots_delete),
                    enabled = actionsEnabled,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                )
            }
            if (bot.webAppUrl.isNotBlank()) {
                DeveloperBotActionButton(
                    text = stringResource(R.string.developer_bots_open_miniapp),
                    enabled = actionsEnabled,
                    onClick = onOpenMiniApp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            DeveloperBotActionButton(
                text = stringResource(R.string.developer_bots_open_chat),
                enabled = actionsEnabled && bot.enabled,
                onClick = onOpenChat,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DeveloperBotActionButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
    ) {
        Text(
            text = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DeveloperBotDeleteDialog(
    bot: BotUi,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MaodouDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = stringResource(R.string.developer_bots_delete_confirm_title),
        message = stringResource(R.string.developer_bots_delete_confirm_message, bot.name),
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = onConfirm,
            ) {
                Text(
                    stringResource(R.string.developer_bots_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
