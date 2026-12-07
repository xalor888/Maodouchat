package com.maodouchat.ui.screen.ai

import android.content.Intent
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.maodouchat.ai.agent.MaodouAgentHistoryEditor
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.domain.messaging.AgentConversationExportPolicy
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
    var confirmClear by remember { mutableStateOf(false) }
    val clearDoneMessage = stringResource(R.string.ai_clear_history_done)
    val clearBusyMessage = stringResource(R.string.ai_clear_history_busy)
    val exportEmptyMessage = stringResource(R.string.ai_export_empty)
    val exportChooserTitle = stringResource(R.string.ai_export_chooser)
    val exportUserLabel = stringResource(R.string.ai_export_user_label)
    val exportAssistantLabel = stringResource(R.string.ai_export_assistant_label)

    fun exportConversation() {
        val text = AgentConversationExportPolicy.toMarkdown(
            messages.toList(),
            userLabel = exportUserLabel,
            assistantLabel = exportAssistantLabel
        )
        if (text.isBlank()) {
            Toast.makeText(context, exportEmptyMessage, Toast.LENGTH_SHORT).show()
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, exportChooserTitle))
    }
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
        AgentTopBar(
            running = running,
            onBack = onBack,
            canClearHistory = messages.isNotEmpty() && !running && pending == null,
            onClearHistory = { confirmClear = true },
            onExport = { exportConversation() }
        )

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

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.ai_clear_history_title)) },
            text = { Text(stringResource(R.string.ai_clear_history_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        if (MaodouAgentHistoryEditor.clear(context)) {
                            Toast.makeText(context, clearDoneMessage, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, clearBusyMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.ai_clear_history),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}
