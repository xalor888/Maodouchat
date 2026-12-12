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
    val arguments: String? = null
)
