package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
fun MaodouAgentScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit = {}, onOpenAiTasks: (String) -> Unit = {}, onOpenSettings: () -> Unit = onBack) {
    val context = LocalContext.current
    AgentScreenBootstrap(context)
    val messages = MaodouAgentService.messages; val expiredNotice = rememberExpiredApprovalNotice()
    val pending = MaodouAgentService.pendingApproval.value; val inbox = MaodouAiInbox.state.value
    val digest = MaodouUnreadDigest.state.value; val extract = MaodouInboxExtract.state.value
    val handled = MaodouInboxExtract.handled.value
    val error = agentErrorMessage()
    val running = MaodouAgentService.ballState.value == BallState.RUNNING
    val hasStreaming = MaodouAgentService.hasStreaming.value; val listState = rememberLazyListState()
    AgentScrollToLatestEffect(listState, messages.size, hasStreaming, pending != null)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
            onOpenSettings = onOpenSettings,
        )

        if (!inbox.open) {
            AgentApprovalBottomStack(
                pending = pending,
                expiredNotice = expiredNotice.visible,
                running = running,
                error = error,
                onApprove = { MaodouAgentService.approvePending(context) },
                onReject = { MaodouAgentService.rejectPending(context) },
                onDismissExpiredNotice = expiredNotice::dismiss,
                onSend = { AgentMessageActions.submit(context, it) },
                onStop = { MaodouAgentService.cancelTurn() },
                onOpenSettings = onOpenSettings,
            )
        }
    }
}
