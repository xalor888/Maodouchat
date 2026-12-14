package com.maodouchat.domain.messaging

// 模型聊天是否走流式：端点开流且调用方要增量即开流。
// 三种协议（Chat Completions / Anthropic Messages / OpenAI Responses）的 SSE
// 解析器都已支持 text/tool 增量（LocalAiSseCodec），带工具目录同样可以流式，
// 不存在「未支持而必须回落整段」的协议组合；未开流或没有增量回调时才拒绝。
object AgentChatStreamPolicy {

    fun shouldStream(
        streamEnabled: Boolean,
        hasDelta: Boolean,
        tools: List<*>? = null,
        protocol: LocalAiProtocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS,
    ): Boolean {
        if (!streamEnabled || !hasDelta) return false
        return true
    }
}
