package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentSessionController
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.ui.theme.MaodouDesign

// 助手主内容：消息时间线 + 输入栏 + 会话列表入口。
// 从 MaodouAgentScreen 抽出，避免热点文件（行数棘轮）继续变胖。
@Composable
internal fun MaodouAgentScreenContent(onBack: () -> Unit) {
    val context = LocalContext.current

    val messages = MaodouAgentService.messages
    val pending = MaodouAgentService.pendingApproval.value
    val error = agentErrorMessage()
    val running = MaodouAgentService.ballState.value == BallState.RUNNING
    val streamingText = MaodouAgentService.streamingText.value
    val listState = rememberLazyListState()
    var showSessions by remember { mutableStateOf(false) }
    val sessionStartedMessage = stringResource(R.string.ai_session_started)
    val sessionDeletedMessage = stringResource(R.string.ai_session_deleted)
    val sessionRenamedMessage = stringResource(R.string.ai_session_renamed)
    LaunchedEffect(messages.size, streamingText) {
        val total = messages.size + if (streamingText.isNotBlank()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding()
    ) {
        AgentTopBar(running = running, onBack = onBack, onOpenSessions = { showSessions = true })

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val visibleMessages = messages.filter { it.role != "system" }

            if (visibleMessages.isEmpty() && streamingText.isBlank()) {
                AgentWelcomePane { query -> MaodouAgentService.send(context, query) }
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

        AnimatedVisibility(
            visible = error != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = error.orEmpty(),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tight)
                )
            }
        }

        if (pending != null) {
            AgentApprovalCard(
                pending = pending,
                onApprove = { MaodouAgentService.approvePending(context) },
                onReject = { MaodouAgentService.rejectPending(context) }
            )
        }

        AgentInputBar(
            running = running,
            hasPending = pending != null,
            onSend = { MaodouAgentService.send(context, it) }, onStop = { MaodouAgentService.cancelTurn() },
        )
    }

    if (showSessions) {
        AgentSessionSheet(
            onDismiss = { showSessions = false },
            onSelect = { MaodouAgentSessionController.switchSession(it) },
            onNewSession = {
                MaodouAgentSessionController.newSession(context)
                Toast.makeText(context, sessionStartedMessage, Toast.LENGTH_SHORT).show()
            },
            onRename = { id, title ->
                val renamed = MaodouAgentSessionController.renameSession(context, id, title)
                if (renamed != null) {
                    Toast.makeText(context, sessionRenamedMessage, Toast.LENGTH_SHORT).show()
                }
                renamed != null
            },
            onDelete = { id ->
                val deleted = MaodouAgentSessionController.deleteSession(context, id)
                if (deleted) {
                    Toast.makeText(context, sessionDeletedMessage, Toast.LENGTH_SHORT).show()
                }
                deleted
            }
        )
    }
}
