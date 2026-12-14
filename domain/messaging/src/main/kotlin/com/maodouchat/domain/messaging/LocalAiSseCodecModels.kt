package com.maodouchat.domain.messaging

data class SseDeltaParts(
    val content: String = "",
    val reasoning: String = "",
    val toolCallDeltas: List<SseToolCallDelta> = emptyList()
)

data class SseToolCallDelta(
    val index: Int,
    val id: String? = null,
    val name: String? = null,
    val arguments: String? = null,
    /**
     * true 表示 [arguments] 是完整参数：先清空已拼接的片段再写入。
     * Responses 的 `response.output_item.done` / `function_call_arguments.done`
     * 会在增量之后补一份完整参数，不能二次拼接。
     */
    val replaceArguments: Boolean = false
)
