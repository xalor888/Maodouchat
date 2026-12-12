package com.maodouchat.domain.messaging

// 模型聊天是否走流式：端点开流且调用方要增量。工具是否可同流由协议决定：
// Chat Completions 已拼 tool_calls，可带工具流式；Responses/Anthropic 仍回落到整段。
object AgentChatStreamPolicy {

    fun shouldStream(
        streamEnabled: Boolean,
        hasDelta: Boolean,
        tools: List<*>? = null,
        protocol: LocalAiProtocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
    ): Boolean {
        if (!streamEnabled || !hasDelta) return false
        if (tools.isNullOrEmpty()) return true
        return protocol == LocalAiProtocol.OPENAI_CHAT_COMPLETIONS
    }
}
