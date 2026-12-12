package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.maodouchat.domain.messaging.AgentAutoScrollPolicy

/**
 * 流式输出时的跟随滚动。
 *
 * 旧实现每来一个 token 就 `animateScrollToItem(last)`：用户向上翻看长回复时会被
 * 不停拽回底部，等于读不了。这里只在「本来就在底部」且「用户没有主动上滑」时才跟。
 */
@Composable
internal fun AgentTranscriptAutoScroll(
    listState: LazyListState,
    totalItems: Int,
    streamingText: String,
) {
    var userScrollPaused by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                userScrollPaused = !AgentAutoScrollPolicy.shouldFollow(
                    lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0,
                    totalItems = listState.layoutInfo.totalItemsCount,
                    userScrollPaused = false
                )
            }
        }
    }

    LaunchedEffect(totalItems, streamingText) {
        if (totalItems <= 0) return@LaunchedEffect
        val follow = AgentAutoScrollPolicy.shouldFollow(
            lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0,
            totalItems = listState.layoutInfo.totalItemsCount,
            userScrollPaused = userScrollPaused
        )
        if (follow) listState.animateScrollToItem(totalItems - 1)
    }
}
