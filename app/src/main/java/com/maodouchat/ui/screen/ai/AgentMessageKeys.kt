package com.maodouchat.ui.screen.ai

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

/**
 * 转录里要渲染的消息。
 *
 * 带 `tool_calls` 的 assistant 行是协议记录（内容通常为空），真正的可见输出是
 * 它后面那张工具卡。旧实现把这类空行也渲染成气泡，屏幕上就是一个个空气泡。
 * 纯文本 assistant 行和 user/tool 行照常显示。
 */
internal fun agentVisibleMessages(messages: List<AgentChatMessage>): List<AgentChatMessage> =
    messages.filter { message ->
        when {
            message.role == "system" -> false
            message.role == "assistant" && message.toolCalls.isNotEmpty() && message.content.isBlank() -> false
            else -> true
        }
    }
