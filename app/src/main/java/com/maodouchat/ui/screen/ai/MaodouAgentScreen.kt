package com.maodouchat.ui.screen.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.core.model.BallState
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun MaodouAgentScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MaodouAgentService.init(context) }

    val messages = MaodouAgentService.messages
    val pending = MaodouAgentService.pendingApproval.value
    val error = agentErrorMessage()
    val running = MaodouAgentService.ballState.value == BallState.RUNNING
    val streamingActive = rememberStreamingActive()
    val visibleMessages = rememberAgentVisibleMessages(messages)
    val listState = rememberLazyListState()
    // 只在「新增了一条消息 / 流式气泡刚出现」时滚到底；逐 token 重启
    // animateScrollToItem 会把同一条动画反复打断，滚动观感抖动且每帧都有额外布局。
    LaunchedEffect(visibleMessages.size, streamingActive) {
        val total = visibleMessages.size + if (streamingActive) 1 else 0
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
            if (visibleMessages.isEmpty() && !streamingActive) {
                AgentWelcomePane { query -> MaodouAgentService.send(context, query) }
            } else {
                AgentTranscriptList(
                    messages = visibleMessages,
                    streamingActive = streamingActive,
                    running = running,
                    listState = listState,
                )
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
}
