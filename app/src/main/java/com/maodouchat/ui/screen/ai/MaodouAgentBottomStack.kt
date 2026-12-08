package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.maodouchat.domain.messaging.PendingAgentApproval

/**
 * 审批卡 + 输入栏的底部容器：两者作为同一个整体参与测量。
 *
 * 此前 Screen 直接把它们作为 Column 的普通子项：正文用 `weight(1f)` 先占满，
 * 剩下的高度才分给底部，长参数审批卡与键盘同时出现时会被压扁。
 * 现在底部按自身高度测量，正文占剩余空间；审批卡进入时还会自动滚到可见区。
 */
@Composable
internal fun AgentApprovalBottomStack(
    pending: PendingAgentApproval?,
    running: Boolean,
    error: String?,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    imeInsets: WindowInsets = WindowInsets.ime,
    navigationBarInsets: WindowInsets = WindowInsets.navigationBars,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(BOTTOM_STACK_TAG)
            .windowInsetsPadding(imeInsets.union(navigationBarInsets)),
    ) {
        Column(Modifier.fillMaxWidth().testTag(BOTTOM_CONTENT_TAG)) {
            if (error != null) {
                AgentErrorBanner(error)
            }
            if (pending != null) {
                AgentApprovalCard(
                    pending = pending,
                    onApprove = onApprove,
                    onReject = onReject,
                )
            }
            AgentInputBar(
                running = running,
                hasPending = pending != null,
                onSend = onSend,
                onStop = onStop,
            )
        }
    }
}

internal const val BOTTOM_STACK_TAG = "agentApprovalBottomStack"
internal const val BOTTOM_CONTENT_TAG = "agentApprovalBottomContent"

/**
 * 列表滚到底的生产入口：消息增长、流式/思考、审批卡出现都必须让末条可见。
 * 审批卡虽然不进入列表，但出现时会挤压正文视口，所以 pending 也作为 key。
 */
@Composable
internal fun AgentScrollToLatestEffect(
    listState: LazyListState,
    messageCount: Int,
    hasStreaming: Boolean,
    pendingApproval: Boolean,
) {
    LaunchedEffect(messageCount, hasStreaming, pendingApproval) {
        val total = messageCount + if (hasStreaming) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }
}
