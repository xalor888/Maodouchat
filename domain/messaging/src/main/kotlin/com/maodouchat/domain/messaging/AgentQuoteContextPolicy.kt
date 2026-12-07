package com.maodouchat.domain.messaging

/**
 * 引用某条消息提问时的上下文拼装。
 *
 * 引用块用 Markdown 的 `>` 行，模型与纯文本气泡都能读懂；正文超过上限时截断，
 * 避免把一整段长回复重新塞进下一轮上下文。
 */
object AgentQuoteContextPolicy {

    const val MAX_QUOTE_CHARS: Int = 200

    const val MAX_QUOTE_LINES: Int = 6

    fun quoteBlock(message: AgentChatMessage): String {
        val body = message.content.trim().replace("\r\n", "\n")
        if (body.isEmpty()) return ""
        val clipped = if (body.length > MAX_QUOTE_CHARS) {
            body.take(MAX_QUOTE_CHARS).trimEnd() + "…"
        } else {
            body
        }
        return clipped.split('\n')
            .take(MAX_QUOTE_LINES)
            .joinToString("\n") { "> $it" }
    }

    fun compose(userText: String, quoted: AgentChatMessage?): String {
        val text = userText.trim()
        if (quoted == null) return text
        val block = quoteBlock(quoted)
        if (block.isEmpty()) return text
        return "$block\n\n$text"
    }
}
