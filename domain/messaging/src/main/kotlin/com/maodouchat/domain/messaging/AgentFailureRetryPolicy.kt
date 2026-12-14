package com.maodouchat.domain.messaging

/**
 * AI 会话失败的重试语义。
 *
 * 之前所有失败都是一句通用错误：用户不知道「再点一次」有没有用，也不知道重试会不会
 * 把已经发出去的消息再发一遍。这里把三件事定死：
 *
 * 1. 哪些失败可重试——网络/限流/超时/服务端 5xx/上游 5xx 可重试；
 *    鉴权/未配置/未知不可重试。
 * 2. 重试必须复用同一 `tool_call id`：副作用工具以 callId 去重，重试只补结果，
 *    不会第二次执行。
 * 3. 已执行过的工具结果直接回放，不再跑一遍。
 */
object AgentFailureRetryPolicy {

    data class Failure(
        val kind: AgentErrorPresentationPolicy.Kind,
        val retryable: Boolean,
        val reason: String
    )

    fun classify(message: String?): Failure {
        val kind = AgentErrorPresentationPolicy.classify(message)
        return Failure(kind = kind, retryable = isRetryable(kind), reason = reasonFor(kind))
    }

    fun isRetryable(kind: AgentErrorPresentationPolicy.Kind): Boolean = when (kind) {
        AgentErrorPresentationPolicy.Kind.NETWORK,
        AgentErrorPresentationPolicy.Kind.RATE_LIMITED,
        AgentErrorPresentationPolicy.Kind.TIMEOUT,
        AgentErrorPresentationPolicy.Kind.SERVER,
        AgentErrorPresentationPolicy.Kind.UPSTREAM -> true
        AgentErrorPresentationPolicy.Kind.AUTH,
        AgentErrorPresentationPolicy.Kind.DISABLED,
        AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING,
        // 原样重试仍是同一个超长上下文 / 同一份额度，必须先改输入或充值。
        AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG,
        AgentErrorPresentationPolicy.Kind.QUOTA,
        AgentErrorPresentationPolicy.Kind.UNKNOWN -> false
    }

    private fun reasonFor(kind: AgentErrorPresentationPolicy.Kind): String = when (kind) {
        AgentErrorPresentationPolicy.Kind.NETWORK -> "网络不可用"
        AgentErrorPresentationPolicy.Kind.RATE_LIMITED -> "模型限流"
        AgentErrorPresentationPolicy.Kind.TIMEOUT -> "请求超时"
        AgentErrorPresentationPolicy.Kind.SERVER -> "模型服务 5xx"
        AgentErrorPresentationPolicy.Kind.UPSTREAM -> "上游返回错误"
        AgentErrorPresentationPolicy.Kind.AUTH -> "鉴权失败"
        AgentErrorPresentationPolicy.Kind.DISABLED -> "AI 未开启"
        AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING -> "未配置模型"
        AgentErrorPresentationPolicy.Kind.CONTENT_TOO_LONG -> "内容超出模型上下文"
        AgentErrorPresentationPolicy.Kind.QUOTA -> "模型额度不足"
        AgentErrorPresentationPolicy.Kind.UNKNOWN -> "未知错误"
    }

    /** 去重键：`callId` 非空就用它，否则退回 `name + arguments`。 */
    fun callKey(call: AgentToolCall): String =
        call.id.takeIf { it.isNotBlank() } ?: "${call.name}|${call.argumentsJson}"

    /** 已拿到结果的调用（含用户拒绝/工具报错）都算已执行，重试只回放。 */
    fun alreadyExecuted(call: AgentToolCall, history: List<AgentChatMessage>): AgentChatMessage? {
        if (call.id.isNotBlank()) {
            return history.lastOrNull { row -> row.role == "tool" && row.toolCallId == call.id }
        }
        return history.lastOrNull { row ->
            row.role == "tool" && row.toolName == call.name && row.content.isNotBlank()
        }
    }

    const val MISSING_TOOL_RESULT: String = "Error: tool result missing"

    /**
     * 重试前把半截 `assistant(tool_calls)` 补成合法形状，避免重试再撞 400：
     * 每个声明了却没拿到结果的 call 补一条占位 tool 行，孤立 tool 行丢弃。
     */
    fun prepareRetry(history: List<AgentChatMessage>): List<AgentChatMessage> {
        val out = ArrayList<AgentChatMessage>(history.size)
        var pending: ArrayDeque<AgentToolCall> = ArrayDeque()

        fun flushMissing() {
            while (pending.isNotEmpty()) {
                val call = pending.removeFirst()
                out += AgentChatMessage(
                    role = "tool",
                    content = MISSING_TOOL_RESULT,
                    toolCallId = call.id,
                    toolName = call.name
                )
            }
        }

        history.forEach { message ->
            when (message.role) {
                "tool" -> {
                    val id = message.toolCallId
                    if (id.isNullOrBlank()) return@forEach
                    val index = pending.indexOfFirst { it.id == id }
                    if (index < 0) return@forEach
                    while (pending.isNotEmpty() && pending.first().id != id) {
                        val skipped = pending.removeFirst()
                        out += AgentChatMessage(
                            role = "tool",
                            content = MISSING_TOOL_RESULT,
                            toolCallId = skipped.id,
                            toolName = skipped.name
                        )
                    }
                    val matched = pending.removeFirst()
                    out += message.copy(
                        toolCallId = matched.id,
                        toolName = message.toolName?.takeIf { it.isNotBlank() } ?: matched.name,
                        content = message.content.ifBlank { MISSING_TOOL_RESULT }
                    )
                }
                "assistant" -> {
                    flushMissing()
                    val calls = message.toolCalls.filter { it.id.isNotBlank() }.distinctBy { it.id }
                    pending = ArrayDeque(calls)
                    out += if (calls.size == message.toolCalls.size) message else message.copy(toolCalls = calls)
                }
                else -> {
                    flushMissing()
                    out += message
                }
            }
        }
        flushMissing()
        return out
    }

    /** 重试复用最后一条用户消息，不再追加第二遍。 */
    fun retryUserText(history: List<AgentChatMessage>, fallback: String): String =
        history.lastOrNull { it.role == "user" }?.content?.takeIf { it.isNotBlank() } ?: fallback
}
