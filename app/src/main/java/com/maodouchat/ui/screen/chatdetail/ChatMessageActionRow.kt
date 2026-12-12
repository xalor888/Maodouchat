package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.domain.conversation.ChatListReceiptPolicy
import com.maodouchat.core.model.ReadCountUi
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.ui.component.MessageStatusIcon
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 这一行是否真的需要「已读/状态」脚注。
 *
 * 调用点先用它做条件调用：`MessageActionRow` 自己会 early-return，但一次 composable
 * 调用本身就是一个冷组合 scope——对方发来的普通行不该为它买单（第 10 轮 §12）。
 */
internal fun shouldShowMessageActionRow(isOwnMessage: Boolean, groupReadCount: ReadCountUi?): Boolean =
    isOwnMessage || groupReadCount != null

@Composable
internal fun MessageActionRow(
    message: Message,
    isOwnMessage: Boolean,
    isGroupChat: Boolean,
    groupReadCount: ReadCountUi?,
    onStatusClick: ((Message) -> Unit)?
) {
    // 回复入口只保留长按菜单/滑动手势；气泡下方的裸 "Reply" 文本按钮是重复入口，已移除。
    if (!shouldShowMessageActionRow(isOwnMessage, groupReadCount)) return

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        modifier = Modifier.padding(
            top = MaodouDesign.Spacing.xxs,
            start = if (isOwnMessage) MaodouDesign.Elevation.none else MaodouDesign.Size.composerButton,
            end = if (isOwnMessage) MaodouDesign.Spacing.rowGutter else MaodouDesign.Elevation.none
        )
    ) {
        if (isOwnMessage) {
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.actionButton)
                    .clickable(enabled = onStatusClick != null) {
                        onStatusClick?.invoke(message)
                    },
                contentAlignment = Alignment.Center
            ) {
                MessageStatusIcon(
                    status = ChatListReceiptPolicy.displayStatus(
                        message.status,
                        isGroup = isGroupChat
                    )
                )
            }
        }

        groupReadCount?.let { count ->
            val readProgress = if (count.total > 0) {
                (count.read.toFloat() / count.total.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val readDescription = stringResource(
                R.string.chat_group_read_status,
                count.read,
                count.total
            )
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.actionButton)
                    .semantics { contentDescription = readDescription }
                    .clickable(enabled = onStatusClick != null) {
                        onStatusClick?.invoke(message)
                    },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    progress = { readProgress },
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                    strokeWidth = MaodouDesign.Elevation.card,
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}
