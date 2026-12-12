package com.maodouchat.domain.messaging

/**
 * 会话历史的上下文预算。
 *
 * 旧实现只按条数截断（`takeLast(historyMessageLimit)`）：单条工具结果可以几万字，
 * 200 轮长对话即便条数没超，token 也早就撞穿上下文上限 → 上游 400。
 *
 * 这里按「轮」裁剪：保留最近 N 轮完整原文，更早的轮折叠成一条摘要占位。
 * 轮边界只认 `user` 行，所以 `assistant(tool_calls)` 与它的 `tool` 结果永远在同一轮里，
 * 不可能被裁开（第 1 轮修的 400 就是配对被切开）。
 */
object AgentSessionHistory {

    const val SUMMARY_MARKER: String = "[较早对话摘要]"

    /** 单条工具结果进上下文前的最长字符数；超长结果只截断不删除，配对仍完整。 */
    const val MAX_TOOL_RESULT_CHARS: Int = 6_000

    const val DEFAULT_KEEP_RECENT_TURNS: Int = 6

    /** 预算下限：再小的上下文窗口也要留得下一轮对话。 */
    const val MIN_BUDGET_TOKENS: Int = 512

    const val TRUNCATED_SUFFIX: String = "…[已截断]"

    data class Result(
        val messages: List<AgentChatMessage>,
        val estimatedTokens: Int,
        val droppedMessages: Int,
        val summaryApplied: Boolean
    )

    /** 估算 token：4 字符 ≈ 1 token，另加每条约 4 token 的结构开销。 */
    fun estimateTokens(messages: List<AgentChatMessage>): Int {
        var total = 0
        messages.forEach { message ->
            total += MESSAGE_OVERHEAD_TOKENS + estimateTextTokens(message.content)
            message.toolCalls.forEach { call ->
                total += MESSAGE_OVERHEAD_TOKENS +
                    estimateTextTokens(call.name) +
                    estimateTextTokens(call.argumentsJson)
            }
        }
        return total
    }

    fun estimateTextTokens(text: String): Int = (text.length + 3) / 4

    /** 只算 system 提示占的 token，供上层核对「历史窗口」本身是否在预算内。 */
    fun systemPromptAllowance(messages: List<AgentChatMessage>): Int =
        estimateTokens(messages.filter { it.role == "system" })

    /** 给模型的历史预算 = 上下文窗口 − 输出预留（至少留 [MIN_BUDGET_TOKENS]）。 */
    fun budgetFor(provider: LocalAiProvider): Int {
        val window = provider.clampedContextWindow()
        val reserve = provider.clampedMaxTokens()
        return (window - reserve).coerceAtLeast(MIN_BUDGET_TOKENS)
    }

    /**
     * 按 `user` 行切轮：一轮 = 一条 user 及其后所有 assistant/tool 行，直到下一条 user。
     * 首条 user 之前若还有行（旧数据/系统行），单独成一组，避免丢失配对。
     */
    fun splitTurns(history: List<AgentChatMessage>): List<List<AgentChatMessage>> {
        val turns = mutableListOf<MutableList<AgentChatMessage>>()
        history.forEach { message ->
            val startsNewTurn = message.role == "user" && turns.isNotEmpty() &&
                turns.last().any { it.role == "user" }
            if (turns.isEmpty() || startsNewTurn) turns += mutableListOf(message) else turns.last() += message
        }
        return turns
    }

    fun trim(
        history: List<AgentChatMessage>,
        budgetTokens: Int = MIN_BUDGET_TOKENS,
        keepRecentTurns: Int = DEFAULT_KEEP_RECENT_TURNS
    ): Result {
        val budget = budgetTokens.coerceAtLeast(MIN_BUDGET_TOKENS)
        if (estimateTokens(history) <= budget) {
            return Result(history, estimateTokens(history), droppedMessages = 0, summaryApplied = false)
        }

        val capped = history.map(::capToolResult)
        val turns = splitTurns(capped)
        val keepCount = keepRecentTurns.coerceAtLeast(1)
        var keep = turns.takeLast(keepCount)
        val older = turns.dropLast(keep.size)
        val olderMessages = older.sumOf { it.size }

        val summary = summaryMessage(olderMessages, older.size)
        var window = listOf(summary) + keep.flatten()
        // 摘要 + 最近 N 轮仍超预算：从最旧的保留轮开始丢，至少留最后一轮。
        while (estimateTokens(window) > budget && keep.size > 1) {
            keep = keep.drop(1)
            window = listOf(summaryMessage(olderMessages, older.size)) + keep.flatten()
        }
        // 只剩一轮还超预算：优先压缩工具结果，再压缩最长文本，绝不删掉配对行。
        if (estimateTokens(window) > budget) {
            window = shrinkToBudget(window, budget)
        }

        val keptMessages = window.size - 1
        val dropped = (history.size - keptMessages).coerceAtLeast(0)
        return Result(
            messages = window,
            estimatedTokens = estimateTokens(window),
            droppedMessages = dropped,
            summaryApplied = olderMessages > 0
        )
    }

    private fun capToolResult(message: AgentChatMessage): AgentChatMessage {
        if (message.role != "tool") return message
        if (message.content.length <= MAX_TOOL_RESULT_CHARS) return message
        val head = message.content.take(MAX_TOOL_RESULT_CHARS - TRUNCATED_SUFFIX.length)
        return message.copy(content = head + TRUNCATED_SUFFIX)
    }

    private fun summaryMessage(olderMessages: Int, olderTurns: Int): AgentChatMessage =
        AgentChatMessage(
            role = "user",
            content = "$SUMMARY_MARKER 更早的 $olderTurns 轮（$olderMessages 条消息）已折叠。" +
                "需要细节时请重新调用工具查询，不要假设已看过这些内容。"
        )

    /** 逐条对半压缩最大的那条内容，直到进入预算；行与配对保持原样。 */
    private fun shrinkToBudget(
        window: List<AgentChatMessage>,
        budget: Int
    ): List<AgentChatMessage> {
        val mutable = window.toMutableList()
        var guard = 0
        while (estimateTokens(mutable) > budget && guard++ < 64) {
            val target = mutable.indices
                .filter { mutable[it].content.length > 32 }
                .maxByOrNull { mutable[it].content.length }
                ?: break
            val row = mutable[target]
            val keepChars = (row.content.length / 2).coerceAtLeast(16)
            val head = row.content.take(keepChars)
            mutable[target] = row.copy(content = head + TRUNCATED_SUFFIX)
        }
        return mutable
    }

    private const val MESSAGE_OVERHEAD_TOKENS: Int = 4
}
