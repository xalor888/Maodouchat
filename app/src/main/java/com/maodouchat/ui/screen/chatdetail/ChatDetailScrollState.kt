package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal class ChatDetailScrollState(private val listState: LazyListState) {
    /** 是否在底部附近（第一条可见项 index ≤ 1）：控制自动贴底与悬浮按钮显隐。 */
    var isNearBottom: Boolean by mutableStateOf(computeIsNearBottom())
        private set

    /** 滚动到顶部附近（距最老项 6 条内）时为 true，Route 侧触发 `loadOlderMessages()`。 */
    var shouldLoadOlderMessages: Boolean by mutableStateOf(computeShouldLoadOlderMessages())
        private set

    /** 不在底部时收到的新消息计数；回到附近或点悬浮按钮后清零。 */
    var pendingNewMessageCount by mutableIntStateOf(0)

    /** 自动滚动决策上一次见到的最新消息 id；开场 pin 阶段的识别依据。 */
    var lastAutoScrollMessageId by mutableStateOf<String?>(null)

    private fun computeIsNearBottom(): Boolean = listState.firstVisibleItemIndex <= 1

    private fun computeShouldLoadOlderMessages(): Boolean {
        val layout = listState.layoutInfo
        val oldestVisibleIndex = layout.visibleItemsInfo.maxOfOrNull { it.index } ?: return false
        return layout.totalItemsCount > 0 && oldestVisibleIndex >= layout.totalItemsCount - 6
    }

    /**
     * 把两个滚动派生信号从「组合体里读 `derivedStateOf`」换成 `snapshotFlow` + 普通 state。
     *
     * 本仓 compose-runtime 1.11.1 的 `derivedStateOf` 在组合体里读时，依赖每写一次就让读它的
     * scope 失效一次（显式 equality policy 也挡不住，见 docs/render-performance.md §6.1）。
     * 这里 `firstVisibleItemIndex` 每跨一行都会写一次，于是「FAB 是否可见」的分支即使布尔值
     * 不变也会重跑；`layoutInfo` 更是每个滚动像素都变。改用 `snapshotFlow` + `distinctUntilChanged`
     * 后，值不变不写、不重组。初值在构造时同步算好，打开会话不会少一帧。
     */
    suspend fun observeScrollSignals() = coroutineScope {
        launch {
            snapshotFlow { computeIsNearBottom() }
                .distinctUntilChanged()
                .collect { isNearBottom = it }
        }
        launch {
            snapshotFlow { computeShouldLoadOlderMessages() }
                .distinctUntilChanged()
                .collect { shouldLoadOlderMessages = it }
        }
    }

    /**
     * 新消息到达时的自动滚动决策（原 Route 的 `LaunchedEffect(latestId…)` 逐字搬移）。
     *
     * @param scrollToItem 由 Route 注入的合并滚动器调用
     *   （`chatListScroller.scrollToItem(listState, 0, animated = …)`）。
     */
    fun onLatestMessage(
        latestId: String,
        latestSenderId: String,
        currentUserId: String,
        initialTimelineReady: Boolean,
        navigationTargetMessageId: String?,
        navigationHighlightMessageId: String?,
        scrollToItem: (animated: Boolean) -> Unit,
    ) {
        if (navigationTargetMessageId != null || navigationHighlightMessageId != null) {
            lastAutoScrollMessageId = latestId
            return
        }
        val previousId = lastAutoScrollMessageId
        lastAutoScrollMessageId = latestId
        // Open-chat: local seed paints an older tail first; history then prepends newer
        // bubbles in reverseLayout. Keep index 0 until that merge finishes, otherwise
        // the viewport stays on yesterday while list preview already shows today.
        val openingPin = !initialTimelineReady || previousId == null
        if (previousId == latestId && !openingPin) return
        // 决策用 listState 现算，不用缓存 state：flow 收集可能比这一帧晚一步，
        // 用缓存会让「刚上滑就收到新消息」误判为在底部。
        val shouldStickToBottom = openingPin || computeIsNearBottom() || latestSenderId == currentUserId
        if (shouldStickToBottom) {
            scrollToItem(!openingPin)
            pendingNewMessageCount = 0
        } else if (latestSenderId != currentUserId && previousId != latestId) {
            pendingNewMessageCount += 1
        }
    }

    /** 回到底部附近：徽标清零（原 `LaunchedEffect(isNearBottom)` 的逐字搬移）。 */
    fun clearPendingOnNearBottom() {
        if (computeIsNearBottom()) pendingNewMessageCount = 0
    }
}

/** 与原来的逐项 `remember { … }` 等价：`listState` 是 Route 的稳定列表状态。 */
@Composable
internal fun rememberChatDetailScrollState(listState: LazyListState): ChatDetailScrollState =
    remember { ChatDetailScrollState(listState) }
