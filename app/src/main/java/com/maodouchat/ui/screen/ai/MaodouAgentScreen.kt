package com.maodouchat.ui.screen.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.core.model.BallState

@Composable
fun MaodouAgentScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit = {}, onOpenAiTasks: (String) -> Unit = {}) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MaodouAgentService.init(context) }

    val messages = MaodouAgentService.messages
    val pending = MaodouAgentService.pendingApproval.value
    val inbox = MaodouAiInbox.state.value
    val digest = MaodouUnreadDigest.state.value
    val extract = MaodouInboxExtract.state.value
    val handled = MaodouInboxExtract.handled.value
    val error = agentErrorMessage()
    val running = MaodouAgentService.ballState.value == BallState.RUNNING
    val hasStreaming = MaodouAgentService.hasStreaming.value
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, hasStreaming) {
        val total = messages.size + if (hasStreaming) 1 else 0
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
            onOpenInbox = { MaodouAiInbox.open(context) },
        )

        AgentContentPane(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            inbox = inbox,
            digest = digest,
            extract = extract,
            handledKeys = handled,
            messages = messages,
            hasStreaming = hasStreaming, streamingText = MaodouAgentService.streamingText,
            running = running,
            listState = listState,
            onPrompt = { query -> MaodouAgentService.send(context, query) },
            onOpenChat = onOpenChat.closingInboxFirst(),
            onOpenAiTasks = onOpenAiTasks.closingInboxFirst(),
        )

        if (!inbox.open) {
            AnimatedVisibility(visible = error != null, enter = fadeIn(), exit = fadeOut()) {
                AgentErrorBanner(error.orEmpty())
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
    }
}
