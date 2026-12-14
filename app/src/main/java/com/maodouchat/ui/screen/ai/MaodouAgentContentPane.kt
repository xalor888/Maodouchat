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
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.ui.theme.MaodouDesign

/** 从收件箱跳到别的页面：先收起面板，否则返回时会停在收件箱上。 */
internal fun ((String) -> Unit).closingInboxFirst(): (String) -> Unit = { chatId ->
    MaodouAiInbox.close()
    this.invoke(chatId)
}

/**
 * AI 页主体：收件箱打开时占用正文区，否则显示欢迎页或消息列表。
 * 收件箱两个页签的接线都在这里，顶栏与欢迎页只需要一个「打开收件箱」回调。
 */
@Composable
internal fun AgentContentPane(
    modifier: Modifier = Modifier,
    inbox: MaodouAiInbox.UiState,
    digest: MaodouUnreadDigest.State,
    extract: MaodouInboxExtract.State,
    handledKeys: Set<String>,
    messages: List<AgentChatMessage>,
    hasStreaming: Boolean,
    streamingText: State<String>,
    running: Boolean,
    listState: LazyListState,
    onPrompt: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAiTasks: (String) -> Unit,
    onOpenSettings: () -> Unit = {},
    onScopeEnter: (() -> Unit)? = null,
) {
    onScopeEnter?.invoke()
    val context = LocalContext.current
    BackHandler(enabled = inbox.open) { MaodouAiInbox.close() }
    Box(modifier = modifier) {
        if (inbox.open) {
            AiInboxPanel(
                ui = inbox,
                digest = digest,
                extract = extract,
                handled = handledKeys,
                onSelectTab = { MaodouAiInbox.select(context, it) },
                onClose = { MaodouAiInbox.close() },
                onRetryDigest = { MaodouUnreadDigest.retry(context) },
                onRetryExtract = { MaodouInboxExtract.retry(context) },
                onToggleItem = { MaodouAiInbox.toggleHandled(context, it) },
                onOpenChat = onOpenChat,
                onOpenAiTasks = onOpenAiTasks,
                built = MaodouInboxExtract.built.value,
                building = MaodouInboxExtract.building.value,
                onBuildTask = { MaodouInboxExtract.buildTask(context, it) },
                buildErrors = MaodouInboxExtract.buildErrors.value,
            )
            return@Box
        }
        val visibleMessages = messages.filter { it.role != "system" }
        if (visibleMessages.isEmpty() && !hasStreaming) {
            AgentWelcomePane(
                onPrompt = onPrompt,
                onOpenInbox = { MaodouAiInbox.open(context) },
                onOpenSettings = onOpenSettings,
            )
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
                    AgentToolCallRow(message)
                } else {
                    AgentMessageRow(message)
                }
            }

            if (hasStreaming) {
                item { AgentStreamingBubble(streamingText) }
            } else if (running) {
                item { AgentThinkingIndicator() }
            }
        }
    }
}
