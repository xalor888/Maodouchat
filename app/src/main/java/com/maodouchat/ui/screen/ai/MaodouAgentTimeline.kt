package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 助手消息时间线：欢迎页 / 消息列表 / 流式气泡 / 思考指示器。
 * 从 MaodouAgentScreen 抽出，屏幕文件保持热点行数棘轮以下。
 */
@Composable
internal fun AgentTimeline(
    messages: List<AgentChatMessage>,
    streamingText: String,
    running: Boolean,
    listState: LazyListState,
    actionsEnabled: Boolean,
    onQuote: (AgentChatMessage) -> Unit,
    onRegenerate: (AgentChatMessage) -> Unit,
    onEditResend: (AgentChatMessage) -> Unit,
    onWelcomeQuery: (String) -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        val visibleMessages = messages.filter { it.role != "system" }

        if (visibleMessages.isEmpty() && streamingText.isBlank()) {
            AgentWelcomePane(onWelcomeQuery)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
            ) {
                itemsIndexed(visibleMessages, key = { index, message -> agentMessageKey(index, message) }) { _, message ->
                    if (message.role == "tool") {
                        AgentToolStatusCard(message)
                    } else {
                        AgentMessageRow(
                            message = message,
                            actionsEnabled = actionsEnabled,
                            onQuote = onQuote,
                            onRegenerate = onRegenerate,
                            onEditResend = onEditResend
                        )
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
}
