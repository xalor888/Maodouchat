package com.maodouchat.domain.messaging

/**
 * 单次请求的 prompt 预算：超了就按「最旧的先丢」裁剪，而不是把整段历史原样发出去。
 *
 * 估算故意保守（CJK 按 1 字 1 token，其余按 4 字符 1 token），只用于本地预算，
 * 不当作计费口径；服务端返回 usage 时以 usage 为准。
 */
object AiTokenBudgetPolicy {

    /** 单次请求默认上限；约为常见 128k 上下文模型的十分之一，留足回复空间。 */
    const val MAX_PROMPT_TOKENS = 12_000

    data class Trimmed(
        val messages: List<AgentChatMessage>,
        val omittedMessages: Int,
        val promptTokens: Int,
    )

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x2E80..0x9FFF || ch.code in 0xF900..0xFAFF || ch.code in 0x3040..0x30FF) {
                cjk++
            } else {
                other++
            }
        }
        return cjk + (other + 3) / 4
    }

    fun estimateMessage(message: AgentChatMessage): Int =
        estimateTokens(message.content.orEmpty()) + 4

    /**
     * system 消息永远保留；其余从最旧的开始丢，直到落进预算。
     * 单条仍然超预算时把正文裁到预算内，确保请求体不会无限膨胀。
     */
    fun trim(messages: List<AgentChatMessage>, maxPromptTokens: Int = MAX_PROMPT_TOKENS): Trimmed {
        val budget = maxPromptTokens.coerceAtLeast(256)
        val systems = messages.filter { it.role == "system" }
        val conversation = messages.filterNot { it.role == "system" }
        var used = systems.sumOf { estimateMessage(it) }
        val kept = ArrayList<AgentChatMessage>(conversation.size)
        for (message in conversation.asReversed()) {
            val cost = estimateMessage(message)
            if (used + cost > budget && kept.isNotEmpty()) break
            kept.add(message)
            used += cost
        }
        kept.reverse()
        // 裁掉最旧的历史时可能把 assistant(tool_calls) 丢了却留下 tool 回执，
        // 上游会直接 400（#2457 同源问题）——孤儿 tool 消息一并去掉。
        while (kept.isNotEmpty() && kept.first().role == "tool") {
            kept.removeAt(0)
        }
        val trimmed = systems + kept
        val omitted = messages.size - trimmed.size
        if (used > budget) {
            return Trimmed(
                messages = trimmed.map { if (estimateMessage(it) > budget / 2) truncate(it, budget / 2) else it },
                omittedMessages = omitted,
                promptTokens = trimmed.sumOf { estimateMessage(it) }.coerceAtMost(budget),
            )
        }
        return Trimmed(messages = trimmed, omittedMessages = omitted, promptTokens = used)
    }

    /** 用量展示用：1234 → 1.2k，987 → 987。 */
    fun compactTokens(tokens: Int): String {
        if (tokens < 1_000) return tokens.toString()
        val tenths = (tokens + 50) / 100
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0) "${whole}k" else "$whole.${fraction}k"
    }

    private fun truncate(message: AgentChatMessage, maxTokens: Int): AgentChatMessage {
        val text = message.content.orEmpty()
        var end = text.length
        while (end > 0 && estimateTokens(text.substring(0, end)) > maxTokens) {
            end = (end * 9) / 10
        }
        return message.copy(content = text.substring(0, end) + "…")
    }
}

/** 本次运行的模型用量：请求数、prompt/completion token、最近一次被裁掉的历史条数。 */
object AiUsageMeter {

    data class Snapshot(
        val requests: Int = 0,
        val promptTokens: Int = 0,
        val completionTokens: Int = 0,
        val omittedMessages: Int = 0,
    ) {
        val totalTokens: Int get() = promptTokens + completionTokens
    }

    private val _state = kotlinx.coroutines.flow.MutableStateFlow(Snapshot())
    val state: kotlinx.coroutines.flow.StateFlow<Snapshot> = _state

    @Synchronized
    fun onRequest(promptTokens: Int, omittedMessages: Int) {
        val current = _state.value
        _state.value = current.copy(
            requests = current.requests + 1,
            promptTokens = current.promptTokens + promptTokens.coerceAtLeast(0),
            omittedMessages = omittedMessages.coerceAtLeast(0),
        )
    }

    @Synchronized
    fun onResponse(completionTokens: Int) {
        val current = _state.value
        _state.value = current.copy(
            completionTokens = current.completionTokens + completionTokens.coerceAtLeast(0),
        )
    }

    @Synchronized
    fun reset() {
        _state.value = Snapshot()
    }
}
