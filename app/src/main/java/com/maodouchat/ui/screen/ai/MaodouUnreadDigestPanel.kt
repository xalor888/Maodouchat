package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.UnreadDigestChat
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/** 摘要正文超过这个长度就默认折叠，避免一条长摘要把会话列表顶出屏幕。 */
private const val DIGEST_COLLAPSE_CHARS = 220

/**
 * 未读摘要页签：加载 / 空 / 失败 / 成功都在面板内闭环；成功态可跳会话，
 * 长摘要可折叠，生成中可取消。
 */
@Composable
internal fun UnreadDigestSection(
    state: MaodouUnreadDigest.State,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    when (state) {
        MaodouUnreadDigest.State.Idle -> Unit
        MaodouUnreadDigest.State.Loading -> CenteredDigestMessage {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconWide))
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Text(
                    text = stringResource(R.string.ai_unread_digest_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                )
            }
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.ai_inbox_cancel))
            }
        }
        MaodouUnreadDigest.State.Empty -> CenteredDigestMessage {
            Text(
                text = stringResource(R.string.ai_unread_digest_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ai_unread_digest_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        is MaodouUnreadDigest.State.NoText -> CenteredDigestMessage {
            Text(
                text = stringResource(R.string.ai_unread_digest_no_text_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.ai_unread_digest_no_text_body, state.totalUnread),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        is MaodouUnreadDigest.State.Failed -> CenteredDigestMessage {
            Text(
                text = stringResource(R.string.ai_unread_digest_failed),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (state.scopeUnavailable) {
                    stringResource(R.string.ai_unread_digest_scope_error)
                } else {
                    stringResource(state.kind.messageRes())
                },
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.ai_unread_digest_retry))
            }
        }
        is MaodouUnreadDigest.State.Ready -> ReadyDigest(
            state = state,
            onRetry = onRetry,
            onOpenChat = onOpenChat,
        )
    }
}

@Composable
private fun CenteredDigestMessage(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
            content = content,
        )
    }
}

@Composable
private fun ReadyDigest(
    state: MaodouUnreadDigest.State.Ready,
    onRetry: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    val isLong = state.summary.length > DIGEST_COLLAPSE_CHARS ||
        state.summary.count { it == '\n' } >= 4
    var expanded by remember(state.summary) { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        item {
            Text(
                text = stringResource(
                    R.string.ai_unread_digest_subtitle,
                    state.chats.size,
                    state.totalUnread,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = LocalChatPalette.current.textSecondary,
            )
        }
        if (state.truncated) {
            item { TruncatedNotice(state.includedMessages, state.totalUnread) }
        }
        item {
            Text(
                text = state.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (!isLong || expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.tight),
            )
        }
        if (isLong) {
            item {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        stringResource(
                            if (expanded) R.string.ai_inbox_collapse else R.string.ai_inbox_expand
                        )
                    )
                }
            }
        }
        items(state.chats, key = { it.chatId }) { chat ->
            DigestChatRow(chat = chat, onOpenChat = onOpenChat)
        }
        item {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.ai_unread_digest_retry))
            }
        }
    }
}

@Composable
internal fun TruncatedNotice(includedMessages: Int, totalUnread: Int) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.sm),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(
                R.string.ai_unread_digest_truncated,
                includedMessages,
                totalUnread,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.md,
                vertical = MaodouDesign.Spacing.tight,
            ),
        )
    }
}

@Composable
private fun DigestChatRow(chat: UnreadDigestChat, onOpenChat: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.md),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        onClick = { onOpenChat(chat.chatId) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.md,
                vertical = MaodouDesign.Spacing.sm,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.ai_unread_digest_chat_row,
                    chat.title,
                    chat.unreadCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Outlined.ArrowForward,
                contentDescription = stringResource(R.string.ai_unread_digest_open_chat),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
