package com.maodouchat.core.model

import kotlinx.serialization.Serializable

@Serializable
data class AiGroupTask(
    val title: String,
    val owner: String? = null,
    val dueText: String? = null,
    val dueAt: Long? = null
) {
    companion object {
        /** 群助手回答里的一行标题上限，超出按模型输出异常截断。 */
        const val MAX_TITLE_CHARS: Int = 300

        /** 与 GroupAiTaskDrafts 落库上限一致：时间原文只留 120 字，不套用标题截断。 */
        const val MAX_DUE_TEXT_CHARS: Int = 120
    }
}

@Serializable
data class AiAuditLogResponse(
    val id: String,
    val chatId: String? = null,
    val feature: String,
    val model: String? = null,
    val status: String,
    val inputChars: Int = 0,
    val contextMessages: Int = 0,
    val durationMs: Long? = null,
    val error: String? = null,
    val createdAt: Long
)
