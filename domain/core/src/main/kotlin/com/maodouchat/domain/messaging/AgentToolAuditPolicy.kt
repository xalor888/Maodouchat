package com.maodouchat.domain.messaging

/**
 * AI 工具读审计的纯规则：只算「这次读返回了几条」，不碰存储。
 *
 * 读工具的结果是逐行拼接的文本；错误行（`Error:` 前缀）与既有的「无结果」
 * 文案都不代表真实数据行，计数为 0。审计只记元数据（会话 id / 工具名 / 时间 /
 * 条数），不落任何正文。
 */
object AgentToolAuditPolicy {

    private val EMPTY_RESULT_LINES: Set<String> = setOf(
        AgentReadEmptyLinePolicy.NO_CHATS,
        AgentReadEmptyLinePolicy.NO_MESSAGES,
        AgentReadEmptyLinePolicy.NO_MATCHES,
        AgentReadEmptyLinePolicy.NO_STARRED_MESSAGES,
        AgentReadEmptyLinePolicy.NO_PINNED_MESSAGES,
        AgentReadEmptyLinePolicy.NO_CONTACTS,
        AgentReadEmptyLinePolicy.NO_FRIEND_REQUESTS,
        AgentReadEmptyLinePolicy.NO_FRIENDS,
        AgentReadEmptyLinePolicy.NO_USERS,
        AgentReadEmptyLinePolicy.NO_BLOCKED_USERS,
        AgentReadEmptyLinePolicy.NO_POSTS,
        AgentReadEmptyLinePolicy.NO_COMMENTS,
        AgentReadEmptyPolicy.noMissedCalls(),
        AgentReadEmptyPolicy.noDrafts(),
        AgentReadEmptyPolicy.noDraft(),
        AgentReadEmptyPolicy.noTasks(),
        AgentReadEmptyPolicy.noNotifications(),
    )

    fun resultCount(result: String): Int {
        val lines = result.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.isEmpty()) return 0
        if (lines.size == 1 && lines.first() in EMPTY_RESULT_LINES) return 0
        return lines.count { !it.startsWith(ERROR_PREFIX) }
    }

    private const val ERROR_PREFIX = "Error:"
}
