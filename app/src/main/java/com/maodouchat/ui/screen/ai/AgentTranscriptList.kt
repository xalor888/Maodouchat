package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Arrangement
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
 * Agent transcript 列表（从 `MaodouAgentScreen` 抽出）。
 *
 * 拆出原因：`MaodouAgentScreen` 有 121 行的热点棘轮上限，流式性能修复（过滤下沉 +
 * contentType + 稳定 key）会把内容 lambda 撑大。这里只搬不改行为。
 *
 * 流式气泡由 [AgentStreamingBubbleLive] 自己订阅文本，所以父级不会因为逐 token 变化
 * 而重组整个列表。
 */
@Composable
internal fun AgentTranscriptList(
    messages: List<AgentChatMessage>,
    streamingActive: Boolean,
    running: Boolean,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
    ) {
        itemsIndexed(
            messages,
            key = { index, message -> agentMessageKey(index, message) },
            contentType = { _, message -> agentMessageContentType(message) }
        ) { _, message ->
            if (message.role == "tool") {
                AgentToolStatusCard(message)
            } else {
                AgentMessageRow(message)
            }
        }

        if (streamingActive) {
            item(key = "agent_streaming", contentType = "agent_streaming") { AgentStreamingBubbleLive() }
        } else if (running) {
            item(key = "agent_thinking", contentType = "agent_thinking") { AgentThinkingIndicator() }
        }
    }
}
