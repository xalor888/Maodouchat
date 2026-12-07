package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AgentChatMessage
import com.maodouchat.domain.messaging.AgentToolCall
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 同一句话发两次会得到两个完全相等的 AgentChatMessage。
 * 旧 key（hashCode + content）因此重复，LazyColumn 直接抛
 * "Key ... was already used" 崩溃；用列表下标区分后两条消息都能渲染。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentMessageKeyTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `duplicate identical messages do not collide as lazy keys`() {
        val duplicate = AgentChatMessage(role = "user", content = "same text")
        val messages = listOf(duplicate, duplicate)

        compose.setContent {
            LazyColumn {
                itemsIndexed(
                    items = messages,
                    key = { index, message -> agentMessageKey(index, message) },
                ) { _, message ->
                    Text(message.content)
                }
            }
        }

        compose.onAllNodesWithText("same text").assertCountEquals(2)
    }

    /**
     * 带 tool_calls 的 assistant 行是协议记录，内容为空；旧实现把它渲染成
     * 空气泡（真机截图里每张工具卡前面都有一个空壳）。它应该被过滤掉。
     */
    @Test
    fun `blank assistant rows that only carry tool calls are not rendered`() {
        val visible = agentVisibleMessages(
            listOf(
                AgentChatMessage(role = "user", content = "列出会话"),
                AgentChatMessage(
                    role = "assistant",
                    content = "",
                    toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
                ),
                AgentChatMessage(role = "tool", content = "chats", toolCallId = "c1", toolName = "list_chats"),
                AgentChatMessage(role = "assistant", content = "完成")
            )
        )
        assertEquals(listOf("user", "tool", "assistant"), visible.map { it.role })
    }

    @Test
    fun `assistant rows with tool calls and text are kept`() {
        val visible = agentVisibleMessages(
            listOf(
                AgentChatMessage(
                    role = "assistant",
                    content = "我先查一下",
                    toolCalls = listOf(AgentToolCall("c1", "list_chats", "{}"))
                )
            )
        )
        assertEquals(1, visible.size)
        assertEquals("我先查一下", visible.single().content)
    }

    @Test
    fun `system rows are filtered out`() {
        assertEquals(
            0,
            agentVisibleMessages(listOf(AgentChatMessage(role = "system", content = "sys"))).size
        )
    }
}
