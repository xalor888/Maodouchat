package com.maodouchat.domain.messaging

/**
 * 单个工具执行的超时预算。
 *
 * 之前工具调用完全没有超时：一个卡住的查询（本地库锁、网络只读工具）会把整轮
 * 永远挂住，用户只能手动停止。超时后按**普通工具结果**回填给模型，且挂在原
 * `tool_call id` 上——模型可以据此重试，历史链也不会断。
 */
object AgentToolTimeoutPolicy {

    /** 只读工具：本地库/单次网络，超过这个时长基本就是卡死。 */
    const val DEFAULT_TIMEOUT_MILLIS: Long = 20_000L

    /** 模型内改写的工具（`rewrite_text`）另走一次完整请求，给更宽的预算。 */
    const val MODEL_TIMEOUT_MILLIS: Long = 60_000L

    fun timeoutMillis(toolName: String): Long = when (toolName) {
        AgentToolHostPolicy.REWRITE_TOOL_NAME -> MODEL_TIMEOUT_MILLIS
        else -> DEFAULT_TIMEOUT_MILLIS
    }

    fun timeoutResult(toolName: String, millis: Long): String =
        "Error: $toolName timed out after ${millis}ms; it was interrupted and its result is unavailable. " +
            "Retry or tell the user the action could not be completed."
}
