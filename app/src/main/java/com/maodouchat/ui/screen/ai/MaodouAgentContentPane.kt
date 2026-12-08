package com.maodouchat.ui.screen.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.ui.theme.MaodouDesign

/**
 * AI 页主体：未读摘要面板打开时占用正文区，否则显示欢迎页或消息列表。
 */
@Composable
internal fun AgentContentPane(
    modifier: Modifier = Modifier,
    digest: MaodouUnreadDigest.State,
    messages: List<AgentChatMessage>,
    streamingText: String,
    running: Boolean,
    listState: LazyListState,
    onPrompt: (String) -> Unit,
    onSummarizeUnread: () -> Unit,
    onCloseDigest: () -> Unit,
    onRetryDigest: () -> Unit,
    onOpenChat: (String) -> Unit,
) {
    BackHandler(enabled = digest !is MaodouUnreadDigest.State.Idle, onBack = onCloseDigest)
    Box(modifier = modifier) {
        if (digest !is MaodouUnreadDigest.State.Idle) {
            UnreadDigestPanel(
                state = digest,
                onClose = onCloseDigest,
                onRetry = onRetryDigest,
                onOpenChat = onOpenChat,
            )
            return@Box
        }
        val visibleMessages = messages.filter { it.role != "system" }
        if (visibleMessages.isEmpty() && streamingText.isBlank()) {
            AgentWelcomePane(onPrompt = onPrompt, onSummarizeUnread = onSummarizeUnread)
            return@Box
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
        ) {
            itemsIndexed(
                visibleMessages,
                key = { index, message -> agentMessageKey(index, message) }
            ) { _, message ->
                if (message.role == "tool") {
                    AgentToolStatusCard(message)
                } else {
                    AgentMessageRow(message)
                }
            }

            if (streamingText.isNotBlank()) {
                item { AgentStreamingBubble(streamingText) }
            } else if (running) {
                item { AgentThinkingIndicator() }
            }
        }
    }
}
