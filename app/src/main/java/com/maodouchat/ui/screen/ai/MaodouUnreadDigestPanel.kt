package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.UnreadDigestChat
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 未读摘要面板：加载 / 空 / 失败 / 成功四态都在同一个入口内闭环；
 * 成功态把参与摘要的会话列成可点击行，点一下回到对应会话。
 */
@Composable
internal fun UnreadDigestPanel(
    state: MaodouUnreadDigest.State,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ai_unread_digest_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.ai_unread_digest_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when (state) {
            MaodouUnreadDigest.State.Idle -> Unit
            MaodouUnreadDigest.State.Loading -> CenteredDigestMessage {
                CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconWide))
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Text(
                    text = stringResource(R.string.ai_unread_digest_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                )
            }
            MaodouUnreadDigest.State.Empty -> CenteredDigestMessage {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                ) {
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
            }
            is MaodouUnreadDigest.State.NoText -> CenteredDigestMessage {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                ) {
                    Text(
                        text = stringResource(R.string.ai_unread_digest_no_text_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(
                            R.string.ai_unread_digest_no_text_body,
                            state.totalUnread,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
            }
            is MaodouUnreadDigest.State.Failed -> CenteredDigestMessage {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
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
            }
            is MaodouUnreadDigest.State.Ready -> ReadyDigest(
                state = state,
                onRetry = onRetry,
                onOpenChat = onOpenChat,
            )
        }
    }
}

@Composable
private fun CenteredDigestMessage(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

@Composable
private fun ReadyDigest(
    state: MaodouUnreadDigest.State.Ready,
    onRetry: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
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
            item {
                Surface(
                    shape = RoundedCornerShape(MaodouDesign.Radius.sm),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(
                            R.string.ai_unread_digest_truncated,
                            state.includedMessages,
                            state.totalUnread,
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
        }
        item {
            Text(
                text = state.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.tight),
            )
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
