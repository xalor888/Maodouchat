package com.maodouchat.ui.screen.chatdetail

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 输入卡顿回归：敲键盘只改 `inputText`，**不应**让任何一条消息行重组。
 *
 * 改前：`ChatDetailTimelineItem` 直接收整块 `ChatDetailUiState`。该类型在 core/model
 * 里无法标 `@Immutable`（ArchUnit 禁止 core 依赖 androidx），编译器判 unstable，
 * 参数一律视为变化——每敲一个字符，所有可见气泡全部重组。
 *
 * 改后：行只收 `ChatDetailTimelineRowInputs`（不含输入文本），输入文本变化不影响行。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailTimelineRowStabilityTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun typingDoesNotRecomposeMessageRow() {
        rowCompositions = 0
        val chat = Chat(id = "c1", isGroup = true)
        val message = Message(
            id = "m1",
            chatId = "c1",
            senderId = "u2",
            content = "hi",
        )
        val state = ChatDetailUiState(
            chat = chat,
            chatIsGroup = true,
            messages = listOf(message),
            currentUserId = "u1",
            inputText = "",
        )
        val rowInputs = rowInputsFor(state)
        var currentInput by mutableStateOf(state.inputText, referentialEqualityPolicy())

        compose.setContent {
            RowProbe(inputs = rowInputs, inputText = currentInput)
        }
        compose.waitForIdle()
        val baseline = rowCompositions
        assertTrue("前置条件：首帧必须渲染过", baseline > 0)

        // 模拟逐字符输入：只有 inputText 变，行输入快照不变。
        listOf("h", "he", "hel", "hell", "hello").forEach { text ->
            currentInput = text
            compose.waitForIdle()
        }

        assertEquals(
            "输入 5 个字符不应让消息行重组（行输入不应包含 inputText）",
            baseline,
            rowCompositions,
        )
    }

    @Test
    fun rowInputsExcludeInputTextAndAreValueStable() {
        val state = ChatDetailUiState(inputText = "draft", currentUserId = "u1")
        val a = rowInputsFor(state)
        val b = rowInputsFor(state.copy(inputText = "draft plus more"))

        assertEquals("行输入快照必须与 inputText 无关", a, b)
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

private var rowCompositions = 0

@Composable
private fun RowProbe(inputs: ChatDetailTimelineRowInputs, inputText: String) {
    // 读 inputText 只为了模拟「输入框在同一个父级里」；行本身拿不到它。
    RowProbeBody(inputs)
    Text(inputText)
}

@Composable
private fun RowProbeBody(inputs: ChatDetailTimelineRowInputs) {
    rowCompositions++
    Text(inputs.messages.firstOrNull()?.content ?: "-")
}
