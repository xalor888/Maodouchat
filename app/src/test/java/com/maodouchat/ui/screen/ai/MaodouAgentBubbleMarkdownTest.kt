package com.maodouchat.ui.screen.ai

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AgentChatMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AI 回复是 Markdown，但助手气泡一直按纯文本渲染：`**加粗**`、围栏代码块、
 * 列表都带着原始标记出现在气泡里。这里钉死气泡真的走 Markdown 渲染。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAgentBubbleMarkdownTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `assistant bold markdown is rendered without markers`() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = "**加粗**"))
        }
        compose.onNodeWithText("加粗").assertIsDisplayed()
        compose.onNodeWithText("**加粗**").assertDoesNotExist()
    }

    @Test
    fun `assistant fenced code block is rendered as code`() {
        compose.setContent {
            AgentMessageRow(
                AgentChatMessage(role = "assistant", content = "```kotlin\nval answer = 42\n```")
            )
        }
        compose.onNodeWithText("val answer = 42").assertIsDisplayed()
        compose.onNodeWithText("```kotlin", substring = true).assertDoesNotExist()
    }

    @Test
    fun `assistant ordered list keeps its numbers`() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = "1. 第一\n2. 第二"))
        }
        compose.onNodeWithText("1. 第一").assertIsDisplayed()
        compose.onNodeWithText("2. 第二").assertIsDisplayed()
    }

    @Test
    fun `long code line is kept intact for horizontal scrolling`() {
        val line = "val x = " + "1".repeat(400)
        compose.setContent {
            AgentMessageRow(
                AgentChatMessage(role = "assistant", content = "```kotlin\n$line\n```")
            )
        }
        compose.onNodeWithText(line).assertExists()
    }

    @Test
    fun `user text stays plain`() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "user", content = "**不加粗**"))
        }
        compose.onNodeWithText("**不加粗**").assertIsDisplayed()
    }

    @Test
    fun `mention stays visible in markdown reply`() {
        compose.setContent {
            AgentMessageRow(AgentChatMessage(role = "assistant", content = "请 **@张三** 看一下"))
        }
        compose.onNodeWithText("请 @张三 看一下").assertIsDisplayed()
    }
}
