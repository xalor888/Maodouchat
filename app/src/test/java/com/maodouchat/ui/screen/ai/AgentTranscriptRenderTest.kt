package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AgentChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Agent transcript 渲染性能：流式 token 不应让整段 transcript 重新过滤/重新打 key。
 *
 * 改前 `MaodouAgentScreen` 在组合体顶部读 `streamingText.value`，并在 LazyColumn 前
 * 直接 `messages.filter { it.role != "system" }`：每个 token 都让整屏重组一次，
 * 重新过滤整段消息（并让每个可见项重算 `hashCode`——[AgentChatMessage] 的 hashCode
 * 是 O(内容长度)）。这里用**列表实例同一性**断言：读流式状态引起的重组必须复用
 * 同一份过滤结果；只有消息列表本身变化才允许重算。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentTranscriptRenderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun streamingTokenDoesNotRefilterTranscript() {
        val messages = List(40) { index ->
            AgentChatMessage(role = "user", content = "message-$index")
        }
        // 模拟 `streamingText`：顶层读它会让整屏重组（改前的行为）。
        var token by androidx.compose.runtime.mutableStateOf(0)
        var first: List<AgentChatMessage>? = null
        var afterToken: List<AgentChatMessage>? = null

        compose.setContent {
            token
            val visible = rememberAgentVisibleMessages(messages)
            if (first == null) first = visible else if (afterToken == null) afterToken = visible
        }
        compose.waitForIdle()
        token++
        compose.waitForIdle()

        val before = requireNotNull(first) { "首帧没有拿到可见消息列表" }
        val after = requireNotNull(afterToken) { "流式重组没有拿到可见消息列表" }
        assertSame(
            "流式 token 触发的重组重新过滤了 transcript——每帧 O(n) 过滤 + 每项重算 hashCode",
            before,
            after,
        )
    }

    @Test
    fun messageListChangeProducesNewResult() {
        var messages by androidx.compose.runtime.mutableStateOf(1)
        var previous: List<AgentChatMessage>? = null
        var next: List<AgentChatMessage>? = null

        compose.setContent {
            val current = List(messages) { AgentChatMessage(role = "user", content = "m$it") }
            val visible = rememberAgentVisibleMessages(current)
            if (previous == null) previous = visible else if (next == null) next = visible
        }
        compose.waitForIdle()
        messages = 2
        compose.waitForIdle()

        val before = requireNotNull(previous)
        val after = requireNotNull(next)
        assertEquals(1, before.size)
        assertEquals(2, after.size)
        assertNotSame("消息列表变了必须重算，不能复用旧过滤结果", before, after)
    }

    @Test
    fun systemMessagesAreHiddenFromTranscript() {
        val messages = listOf(
            AgentChatMessage(role = "system", content = "hidden"),
            AgentChatMessage(role = "user", content = "shown"),
            AgentChatMessage(role = "assistant", content = "answer"),
        )
        assertEquals(listOf("shown", "answer"), agentVisibleMessages(messages).map { it.content })
    }

    @Test
    fun toolCardsUseTheirOwnContentType() {
        val tool = AgentChatMessage(role = "tool", content = "{}", toolName = "search")
        val assistant = AgentChatMessage(role = "assistant", content = "hi")
        assertEquals("agent_tool", agentMessageContentType(tool))
        assertEquals("agent_message", agentMessageContentType(assistant))
    }
}
