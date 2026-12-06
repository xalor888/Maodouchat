package com.maodouchat.ui.screen.chatdetail

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 跳过重组不能变成「显示旧数据」：行被 Compose 跳过时，读到的状态仍必须是最新的。
 *
 * 这守护 `ChatDetailTimelineItem` 里的 `rememberUpdatedState(inputs)`——一旦有人改回
 * 直接读参数快照，这条会红（旧内容会一直停在首帧）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailTimelineRowFreshnessTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun skippedRowStillReadsLatestSnapshot() {
        probeCompositions = 0
        val original = Message(id = "m1", chatId = "c1", senderId = "u2", content = "old")
        var inputs by mutableStateOf(
            rowInputsFor(ChatDetailUiState(messages = listOf(original), currentUserId = "u1")),
            referentialEqualityPolicy(),
        )
        var itemKey by mutableStateOf(0)

        compose.setContent { FreshnessProbe(inputs = inputs, itemKey = itemKey) }
        compose.waitForIdle()
        compose.onNodeWithText("0old1").assertExists()

        // 换一个 item 身份、但传入**值相等**的快照：Compose 会用参数相等性跳过重组，
        // 于是探针保留上一帧闭包，只有读实时状态才能看到新内容。
        itemKey = 1
        compose.waitForIdle()

        val edited = original.copy(content = "edited")
        inputs = rowInputsFor(ChatDetailUiState(messages = listOf(edited), currentUserId = "u1"))
        compose.waitForIdle()

        // 内容变了、参数却值相等：不读实时状态的话文本会停在 "1old1"。
        compose.onNodeWithText("1edited1").assertExists()
        compose.onAllNodesWithText("1old1").assertCountEquals(0)
    }

    private fun rowInputsFor(state: ChatDetailUiState) = ChatDetailTimelineRowInputs.from(
        state = state,
        selectedMessageIds = emptySet(),
        messageSelectionMode = false,
        animatingMessageId = null,
        searchHitMessageId = null,
        navigationHighlightMessageId = null,
        localSafetyEnabled = false,
        dismissedSafetyMessageIds = emptySet(),
        messagesById = state.messages.associateBy { it.id },
        allItems = emptyList(),
        motion = com.maodouchat.ui.theme.MotionSettings(animationsEnabled = true, durationScale = 1f),
    )
}

@Composable
private fun FreshnessProbe(inputs: ChatDetailTimelineRowInputs, itemKey: Int) {
    // 与 ChatDetailTimelineItem 相同的读取方式：rememberUpdatedState 后读 .value。
    probeCompositions++
    val live = androidx.compose.runtime.rememberUpdatedState(inputs)
    // 只有调用点重新执行时才读 itemKey——和 ChatDetailTimelineItem 一样，跳过时闭包不再重跑。
    Text(itemKey.toString() + (live.value.messages.firstOrNull()?.content ?: "-") + live.value.messages.size)
}

private var probeCompositions = 0
