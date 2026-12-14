package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 消息详情（长按操作面板 → 消息详情）：发送者、发送/编辑时间、转发/回复来源与消息 ID。
 * ID 可复制，便于排障反查；不重复展示正文（正文就在气泡里）。
 */
@Composable
internal fun ChatDetailMessageInfoDialog(
    message: Message,
    senderName: String?,
    isOwn: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val copiedMsg = stringResource(R.string.chat_copied)
    val copyMessageIdLabel = stringResource(R.string.chat_copy_message_id)
    val meta = message.parsedMeta()
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_message_info),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                InfoRow(
                    stringResource(R.string.chat_message_info_sender),
                    if (isOwn) stringResource(R.string.chat_message_info_you)
                    else senderName?.takeIf(String::isNotBlank) ?: message.senderId
                )
                InfoRow(stringResource(R.string.chat_message_info_sent_at), formatDateTime(context, message.timestamp))
                message.editedAt?.let {
                    InfoRow(stringResource(R.string.chat_message_info_edited_at), formatDateTime(context, it))
                }
                meta.forwardedFrom?.takeIf(String::isNotBlank)?.let {
                    InfoRow(stringResource(R.string.chat_message_info_forwarded_from), it)
                }
                meta.replyToId?.let {
                    InfoRow(stringResource(R.string.chat_message_info_reply_to), it)
                }
                InfoRow(stringResource(R.string.chat_message_info_id), message.id)
                TextButton(
                    onClick = {
                        SensitiveClipboard.copyNonSensitive(
                            context = context,
                            label = copyMessageIdLabel,
                            text = message.id,
                            reason = SensitiveClipboard.NonSensitiveReason.MESSAGE_ID,
                        )
                        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.chat_copy_message_id), color = MaterialTheme.colorScheme.primary) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalChatPalette.current.textHint)
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}
