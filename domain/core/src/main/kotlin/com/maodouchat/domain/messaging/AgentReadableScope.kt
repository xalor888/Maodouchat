package com.maodouchat.domain.messaging

/**
 * AI 可取会话集合：本机所有「AI 能不能读这个会话」判断的唯一事实源。
 *
 * 之前每个读路径各自查 `chat_locks` / `SECRET` 会话再过滤，补一个漏一个；
 * 现在由 app 侧 `AgentReadableScopes.forUser()` 统一装配，读路径只认这个对象。
 *
 * [degraded] 表示事实取不到（DAO 异常等）。此时一律不可读（fail-closed）：
 * 宁可 AI 失明，也不要把锁住的会话当成普通会话读出去。
 */
data class AgentReadableScope(
    val secretChatIds: Set<String> = emptySet(),
    val lockedChatIds: Set<String> = emptySet(),
    val secretPeerIds: Set<String> = emptySet(),
    val degraded: Boolean = false,
) {

    fun blocksChat(chatId: String): Boolean =
        degraded || chatId.isBlank() || AiConversationScopePolicy.blockReason(
            isSecret = chatId in secretChatIds,
            isLocked = chatId in lockedChatIds,
            unlocked = false,
        ) != null

    fun allowsChat(chatId: String): Boolean = !blocksChat(chatId)

    fun blocksPeer(peerId: String): Boolean =
        degraded || peerId.isBlank() || peerId in secretPeerIds

    /** 仅用于「按 id 集合过滤」的旧调用点；degraded 时必须配合 [blocksChat] 使用。 */
    fun blockedChatIds(): Set<String> =
        if (degraded) emptySet() else secretChatIds + lockedChatIds

    companion object {

        fun denyAll(): AgentReadableScope = AgentReadableScope(degraded = true)

        fun fromFacts(
            secretChatIds: Collection<String>,
            lockedChatIds: Collection<String>,
            unlockChecker: (String) -> Boolean,
            secretPeerIds: Collection<String>,
        ): AgentReadableScope = AgentReadableScope(
            secretChatIds = secretChatIds.filter { it.isNotBlank() }.toSet(),
            lockedChatIds = lockedChatIds
                .filter { it.isNotBlank() }
                .filterNot(unlockChecker)
                .toSet(),
            secretPeerIds = secretPeerIds.filter { it.isNotBlank() }.toSet(),
        )
    }
}
