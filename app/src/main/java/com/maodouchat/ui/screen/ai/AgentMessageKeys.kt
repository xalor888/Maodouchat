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
