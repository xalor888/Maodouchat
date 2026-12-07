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
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAgentTurnEditor
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentQuoteContextPolicy
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun MaodouAgentScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MaodouAgentService.init(context) }

    val messages = MaodouAgentService.messages
    val pending = MaodouAgentService.pendingApproval.value
    val error = agentErrorMessage()
    val running = MaodouAgentService.ballState.value == BallState.RUNNING
    val streamingText = MaodouAgentService.streamingText.value
    val listState = rememberLazyListState()
    var quoted by remember { mutableStateOf<AgentChatMessage?>(null) }
    var editing by remember { mutableStateOf<AgentChatMessage?>(null) }
    val actionBusyMessage = stringResource(R.string.ai_message_action_busy)
    val actionsEnabled = !running && pending == null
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
        AgentTopBar(running = running, onBack = onBack)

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
                            AgentMessageRow(
                                message = message,
                                actionsEnabled = actionsEnabled,
                                onQuote = {
                                    editing = null
                                    quoted = it
                                },
                                onRegenerate = {
                                    if (!MaodouAgentTurnEditor.regenerate(context, it)) {
                                        Toast.makeText(context, actionBusyMessage, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onEditResend = {
                                    quoted = null
                                    editing = it
                                }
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
            onSend = { text ->
                val target = editing
                if (target != null) {
                    if (!MaodouAgentTurnEditor.editAndResend(context, target, text)) {
                        Toast.makeText(context, actionBusyMessage, Toast.LENGTH_SHORT).show()
                    }
                    editing = null
                } else {
                    MaodouAgentService.send(context, AgentQuoteContextPolicy.compose(text, quoted))
                    quoted = null
                }
            },
            onStop = { MaodouAgentService.cancelTurn() },
            quoted = quoted,
            editing = editing != null,
            prefill = editing?.content,
            prefillKey = editing?.let { System.identityHashCode(it) } ?: 0,
            onClearQuote = { quoted = null },
            onCancelEditing = { editing = null }
        )
    }
}
