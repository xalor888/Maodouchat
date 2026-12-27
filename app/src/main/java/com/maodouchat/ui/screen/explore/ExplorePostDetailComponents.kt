package com.maodouchat.ui.screen.explore

import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.PostCommentDto
import com.maodouchat.domain.conversation.ExploreCommentInputPolicy
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.LocalChatPalette

// 详情页评论输入条（支持回复目标提示条，复用 sendComment/回复状态）
@Composable
internal fun CommentComposerBar(
    text: String,
    isSending: Boolean,
    replyToComment: PostCommentDto?,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onClearReply: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
    ) {
        if (replyToComment != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.explore_reply_to, replyToComment.author.name),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        replyToComment.content,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textSecondary,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                MaodouButton(onClick = onClearReply, style = MaodouButtonStyle.Text) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            OutlinedTextField(
                value = text,
                onValueChange = { onTextChange(ExploreCommentInputPolicy.limit(it)) },
                placeholder = { Text(stringResource(R.string.explore_write_comment)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(MaodouDesign.Radius.md),
                supportingText = {
                    Text(
                        "${text.length}/${ExploreCommentInputPolicy.MAX_COMMENT_LENGTH}",
                        color = if (text.length >= ExploreCommentInputPolicy.MAX_COMMENT_LENGTH) {
                            MaterialTheme.colorScheme.error
                        } else {
                            LocalChatPalette.current.textSecondary
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            )
            IconButton(onClick = onSend, enabled = text.isNotBlank() && !isSending) {
                if (isSending) MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator, sweep = 360f)
                else Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = stringResource(R.string.explore_send), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
