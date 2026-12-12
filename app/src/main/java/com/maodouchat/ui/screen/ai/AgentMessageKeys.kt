package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.maodouchat.domain.messaging.AgentChatMessage

/**
 * LazyColumn key for the agent transcript.
 *
 * Message content is not unique: sending the same text twice produces two equal
 * [AgentChatMessage] values, and keying by `hashCode() to content` made Compose throw
 * "Key ... was already used". The list index is the stable discriminator.
 */
internal fun agentMessageKey(index: Int, message: AgentChatMessage): Any =
    index to message.hashCode()

/** 工具调用卡片与普通消息气泡是两套排版，混用会让滚动回收时错配组合。 */
internal fun agentMessageContentType(message: AgentChatMessage): String =
    if (message.role == "tool") "agent_tool" else "agent_message"

/** 系统提示不进 transcript。 */
internal fun agentVisibleMessages(messages: List<AgentChatMessage>): List<AgentChatMessage> =
    messages.filter { it.role != "system" }

/**
 * 流式输出时每个 token 都会改 `streamingText`。改前 `messages.filter { … }` 直接写在
 * 组合体里：每个 token 都重新过滤整段 transcript、并为每个可见项重算 `hashCode`
 * （[AgentChatMessage] 含内容字符串与 toolCalls 列表，hashCode 是 O(内容长度)）。
 *
 * 这里用 `derivedStateOf`：它只跟踪块内真正读到的快照状态（`SnapshotStateList` 的
 * size 与元素），流式 token 改的是无关状态，不会让它失效。外层 `remember(messages)`
 * 则覆盖「换成另一个列表实例」的情况（不可变 `List` 参数）。
 */
@Composable
internal fun rememberAgentVisibleMessages(messages: List<AgentChatMessage>): List<AgentChatMessage> {
    val visible by remember(messages) { derivedStateOf { agentVisibleMessages(messages) } }
    return visible
}
