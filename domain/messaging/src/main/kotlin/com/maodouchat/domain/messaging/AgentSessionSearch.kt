package com.maodouchat.domain.messaging

/**
 * AI 会话搜索：复用消息搜索的分词契约（[MessageSearchTokenizer]），
 * 标题与每条消息正文各自分词后取并集，避免单条超长消息把 4,000 字符
 * 截断上限吃满、导致后面的消息搜不到。
 */
object AgentSessionSearch {

    const val PREVIEW_CHARS: Int = 60

    private const val MAX_QUERY_CHARS: Int = 200

    fun sortedByRecent(sessions: List<AgentSession>): List<AgentSession> =
        sessions.sortedByDescending { it.updatedAt }

    fun filter(sessions: List<AgentSession>, query: String): List<AgentSession> {
        val tokens = MessageSearchTokenizer.tokens(query.trim().take(MAX_QUERY_CHARS))
        if (tokens.isEmpty()) return sessions
        return sessions.filter { matches(it, tokens) }
    }

    fun preview(session: AgentSession): String =
        session.messages
            .lastOrNull { it.role != "system" && it.role != "tool" }
            ?.content
            ?.trim()
            .orEmpty()
            .take(PREVIEW_CHARS)

    private fun matches(session: AgentSession, tokens: List<String>): Boolean {
        val indexed = buildSet {
            addAll(MessageSearchTokenizer.tokens(session.title))
            session.messages.forEach { addAll(MessageSearchTokenizer.tokens(it.content)) }
        }
        return tokens.all { it in indexed }
    }
}
