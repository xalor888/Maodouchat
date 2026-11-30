package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AgentChatMessage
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
}
