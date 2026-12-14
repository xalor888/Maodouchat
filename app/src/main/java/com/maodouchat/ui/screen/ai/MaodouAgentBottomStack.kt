package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentAutoScrollPolicy
import com.maodouchat.domain.messaging.PendingAgentApproval
import com.maodouchat.ui.theme.MaodouDesign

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
    expiredNotice: Boolean = false,
    running: Boolean,
    error: String?,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onDismissExpiredNotice: () -> Unit = {},
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit = {},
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
            if (expiredNotice) {
                AgentExpiredApprovalNotice(onDismiss = onDismissExpiredNotice)
            }
            if (error != null) {
                val context = LocalContext.current
                AgentErrorBanner(
                    message = error,
                    reason = error,
                    retryable = MaodouAgentService.errorRetryable.value,
                    onRetry = { MaodouAgentService.retry(context) },
                    onDismiss = { MaodouAgentService.dismissError() },
                    onOpenSettings = onOpenSettings,
                )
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

/**
 * 过期提示横幅：只由恢复路径把 `expiredApprovalNotice` 置 true 时出现，
 * 用户点「知道了」后清空状态，后续打开会话不会再弹同一条。
 */
@Composable
internal fun AgentExpiredApprovalNotice(onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(EXPIRED_NOTICE_TAG),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = MaodouDesign.Spacing.lg,
                vertical = MaodouDesign.Spacing.tight,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ai_approval_expired_notice),
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(MaodouDesign.Spacing.sm))
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.ai_approval_expired_dismiss),
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }
}

internal const val BOTTOM_STACK_TAG = "agentApprovalBottomStack"
internal const val BOTTOM_CONTENT_TAG = "agentApprovalBottomContent"
internal const val EXPIRED_NOTICE_TAG = "agentExpiredApprovalNotice"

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
    // 只在「本来就在底部」且「用户没有主动上滑」时跟随：长回复往上翻看时不被拽回底部。
    var userScrollPaused by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                userScrollPaused = !AgentAutoScrollPolicy.shouldFollow(
                    lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0,
                    totalItems = listState.layoutInfo.totalItemsCount,
                    userScrollPaused = false,
                )
            }
        }
    }
    LaunchedEffect(messageCount, hasStreaming, pendingApproval) {
        val total = messageCount + if (hasStreaming) 1 else 0
        // 审批卡出现是要用户立刻处理的阻塞态：此时强制把待确认动作滚进视野；
        // 普通新消息/流式增量才按「原本在底部且未上滑」的判据跟随。
        val follow = pendingApproval || AgentAutoScrollPolicy.shouldFollow(
            lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0,
            totalItems = listState.layoutInfo.totalItemsCount,
            userScrollPaused = userScrollPaused,
        )
        if (total > 0 && follow) listState.animateScrollToItem(total - 1)
    }
}
