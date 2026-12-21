package com.maodouchat.domain.messaging

/**
 * 工具回执在气泡里的展示规则：`Error: ...` 是给模型看的内部回执（英文、可能带异常文本），
 * 不能原样丢给用户；成功结果也只截前 80 字做一行摘要。
 */
object AgentToolResultPresentationPolicy {

    const val ERROR_PREFIX: String = "Error:"
    const val PREVIEW_CHARS: Int = 80

    fun isError(content: String): Boolean =
        content.trimStart().startsWith(ERROR_PREFIX, ignoreCase = true)

    fun preview(content: String): String = content.trim().take(PREVIEW_CHARS)
}
