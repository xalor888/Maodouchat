package com.maodouchat.domain.messaging

/**
 * 把当前会话导出成 Markdown 文本。
 *
 * 只导出用户与助手的对话；工具回执是内部执行痕迹，导出后对读者没有意义。
 * 分享走 Intent，Binder 对 extra 有大小限制，超长会话截断并明确标注。
 */
object AgentConversationExportPolicy {

    const val MAX_EXPORT_CHARS: Int = 100_000

    fun toMarkdown(
        messages: List<AgentChatMessage>,
        userLabel: String,
        assistantLabel: String
    ): String {
        val blocks = messages.mapNotNull { message ->
            val label = when (message.role) {
                "user" -> userLabel
                "assistant" -> assistantLabel
                else -> return@mapNotNull null
            }
            val body = message.content.trim()
            if (body.isEmpty()) return@mapNotNull null
            "**$label**\n\n$body"
        }
        if (blocks.isEmpty()) return ""
        val text = blocks.joinToString("\n\n---\n\n")
        if (text.length <= MAX_EXPORT_CHARS) return text
        return text.take(MAX_EXPORT_CHARS).trimEnd() + "\n\n…"
    }
}
