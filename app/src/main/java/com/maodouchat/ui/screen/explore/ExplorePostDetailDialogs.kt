package com.maodouchat.ui.screen.explore

import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreCommentInputPolicy
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.LocalChatPalette

/**
 * 评论长按操作菜单（原 PostDetailScreen 尾部对话框；状态走参数+回调）。
 */
@Composable
internal fun PostDetailCommentMenuDialog(
    isOwn: Boolean,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit,
    onDismiss: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.explore_comment_actions),
        content = {
            Column {
                TextButton(onClick = onReply, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.explore_comment_reply), modifier = Modifier.fillMaxWidth())
                }
                TextButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.chat_copy), modifier = Modifier.fillMaxWidth())
                }
                if (isOwn) {
                    TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.explore_edit_comment), modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.explore_delete_comment), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    TextButton(onClick = onReport, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.explore_report_comment), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.explore_close)) } }
    )
}

/**
 * 评论编辑弹窗（原 PostDetailScreen 尾部对话框；状态走参数+回调）。
 */
@Composable
internal fun PostDetailEditCommentDialog(
    text: String,
    onTextChange: (String) -> Unit,
    isSaving: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.explore_edit_comment),
        content = {
            OutlinedTextField(
                value = text,
                onValueChange = { onTextChange(ExploreCommentInputPolicy.limit(it)) },
                label = { Text(stringResource(R.string.explore_comment_edit_hint)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                supportingText = {
                    Text(
                        "${text.length}/${ExploreCommentInputPolicy.MAX_COMMENT_LENGTH}",
                        color = if (text.length >= ExploreCommentInputPolicy.MAX_COMMENT_LENGTH) {
                            androidx.compose.material3.MaterialTheme.colorScheme.error
                        } else {
                            LocalChatPalette.current.textSecondary
                        }
                    )
                }
            )
        },
        confirmButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onSave
            ) {
                if (isSaving) {
                    MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Stroke.actionIndicator, sweep = 360f)
                } else {
                    Text(stringResource(R.string.common_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onDismiss
            ) {
                Text(stringResource(R.string.explore_close))
            }
        }
    )
}
