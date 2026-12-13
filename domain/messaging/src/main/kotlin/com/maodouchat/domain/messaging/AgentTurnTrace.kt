package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 一次工具调用的可观测记录（只在本进程内存里，供调试面板展示）。 */
data class AgentTraceTool(
    val name: String,
    val args: String,
    val durationMs: Long,
    val resultChars: Int,
    val resultPreview: String,
)

/** 一轮模型请求；工具轮次会继续留在同一个 turn 里。 */
data class AgentTraceRound(
    val index: Int,
    val model: String,
    val messageCount: Int,
    val toolCount: Int,
    val requestBody: String,
    val outcome: String,
    val response: String,
    val durationMs: Long,
)

data class AgentTurnTraceState(
    val ownerId: String = "",
    val turnId: Long = 0,
    val startedAt: Long = 0,
    val lastEventAt: Long = 0,
    val active: Boolean = false,
    val rounds: List<AgentTraceRound> = emptyList(),
    val tools: List<AgentTraceTool> = emptyList(),
) {
    /**
     * 结束后的轮次按最后一个事件时间定格：否则「本轮耗时」会跟着墙钟一直涨
     * （实测能显示到 370s）。进行中的轮次仍然实时走。
     */
    fun elapsedMs(now: Long): Long {
        if (startedAt == 0L) return 0
        val end = if (active) now else lastEventAt
        return (end - startedAt).coerceAtLeast(0)
    }
}

/**
 * turn 边界纯规则：请求开始建 turn / 追加轮次，工具轮次不结束 turn，
 * 文本或错误结束；超时未关闭的 turn 在新请求到来时自动作废重开。
 *
 * 唯一的例外是自动重试：错误轮次后 3s 内又来的请求属于同一轮（发送方策略是
 * 800ms 退避单次重试，用户手动重发远慢于这个窗口），否则第一次失败的请求会被
 * 挤进上一轮，轨迹条的「N 次请求」会少算。
 */
class AgentTurnTraceReducer(
    private val newTurnGapMs: Long = 180_000,
    private val retryWindowMs: Long = 3_000,
) {
    data class RoundStart(val state: AgentTurnTraceState, val roundIndex: Int)

    fun beginRound(
        state: AgentTurnTraceState,
        now: Long,
        model: String,
        messageCount: Int,
        toolCount: Int,
        requestBody: String,
    ): RoundStart {
        val continues = (state.active && now - state.lastEventAt <= newTurnGapMs) ||
            isRetryContinuation(state, now)
        val base = if (continues) {
            state
        } else {
            AgentTurnTraceState(
                ownerId = state.ownerId,
                turnId = state.turnId + 1,
                startedAt = now,
                lastEventAt = now,
                active = true,
            )
        }
        val index = base.rounds.size + 1
        val round = AgentTraceRound(
            index = index,
            model = model,
            messageCount = messageCount,
            toolCount = toolCount,
            requestBody = requestBody.take(MAX_REQUEST_CHARS),
            outcome = "pending",
            response = "",
            durationMs = 0,
        )
        return RoundStart(
            state = base.copy(rounds = base.rounds + round, lastEventAt = now, active = true),
            roundIndex = index,
        )
    }

    fun finishRound(
        state: AgentTurnTraceState,
        now: Long,
        roundIndex: Int,
        outcome: String,
        response: String,
        durationMs: Long,
    ): AgentTurnTraceState {
        val capped = response.take(MAX_RESPONSE_CHARS)
        return state.copy(
            lastEventAt = now,
            active = outcome == OUTCOME_TOOLS,
            rounds = state.rounds.map { round ->
                if (round.index == roundIndex) {
                    round.copy(
                        outcome = outcome,
                        response = capped,
                        durationMs = durationMs.coerceAtLeast(0),
                    )
                } else {
                    round
                }
            },
        )
    }

    fun addTool(state: AgentTurnTraceState, now: Long, tool: AgentTraceTool): AgentTurnTraceState =
        state.copy(
            lastEventAt = now,
            tools = state.tools + tool.copy(
                resultPreview = tool.resultPreview.take(MAX_TOOL_PREVIEW_CHARS),
                durationMs = tool.durationMs.coerceAtLeast(0),
            ),
        )

    /**
     * 轨迹是进程内单例，换账号时必须清空：请求体/工具结果里有上一账号的聊天内容，
     * 调试面板会把它们原样展示给下一个账号。
     */
    fun ensureOwner(state: AgentTurnTraceState, ownerId: String): AgentTurnTraceState =
        if (state.ownerId == ownerId) state else AgentTurnTraceState(ownerId = ownerId)

    private fun isRetryContinuation(state: AgentTurnTraceState, now: Long): Boolean =
        !state.active &&
            state.rounds.lastOrNull()?.outcome == OUTCOME_ERROR &&
            now - state.lastEventAt in 0..retryWindowMs

    companion object {
        const val OUTCOME_TEXT = "text"
        const val OUTCOME_TOOLS = "tools"
        const val OUTCOME_ERROR = "error"
        const val OUTCOME_PENDING = "pending"
        const val MAX_REQUEST_CHARS = 60_000
        const val MAX_RESPONSE_CHARS = 20_000
        const val MAX_TOOL_PREVIEW_CHARS = 2_000
    }
}

/** 进程内唯一 trace：完整请求体/响应只在调试模式可见，不落盘、不上传。 */
object AgentTurnTrace {
    private val reducer = AgentTurnTraceReducer()
    private val _state = MutableStateFlow(AgentTurnTraceState())
    val state: StateFlow<AgentTurnTraceState> = _state.asStateFlow()

    @Synchronized
    fun beginRound(
        model: String,
        messageCount: Int,
        toolCount: Int,
        requestBody: String,
    ): Int {
        val result = reducer.beginRound(
            _state.value,
            System.currentTimeMillis(),
            model,
            messageCount,
            toolCount,
            requestBody,
        )
        _state.value = result.state
        return result.roundIndex
    }

    @Synchronized
    fun finishRound(
        roundIndex: Int,
        outcome: String,
        response: String,
        durationMs: Long,
    ) {
        _state.value = reducer.finishRound(
            _state.value,
            System.currentTimeMillis(),
            roundIndex,
            outcome,
            response,
            durationMs,
        )
    }

    @Synchronized
    fun addTool(tool: AgentTraceTool) {
        _state.value = reducer.addTool(_state.value, System.currentTimeMillis(), tool)
    }

    @Synchronized
    fun ensureOwner(ownerId: String) {
        val next = reducer.ensureOwner(_state.value, ownerId)
        if (next !== _state.value) _state.value = next
    }

    @Synchronized
    fun reset() {
        _state.value = AgentTurnTraceState()
    }
}
