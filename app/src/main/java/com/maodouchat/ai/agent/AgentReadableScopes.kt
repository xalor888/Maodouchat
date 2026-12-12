package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.domain.messaging.AgentReadableScope
import com.maodouchat.domain.messaging.AgentSecretPeerPolicy
import com.maodouchat.security.ChatLockSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 可取会话集合的唯一装配入口。
 *
 * 读路径（工具、画像、周报、归档建议、OCR、分类……）只允许经由这里拿事实，
 * 再按 [AgentReadableScope] 过滤；任何绕过都会被 `AiReadScopeGateTest` 抓住。
 *
 * 失败语义是 fail-closed：查不到密聊/PIN 事实时返回 [AgentReadableScope.denyAll]，
 * 宁可 AI 读不到，也不把锁住的会话当普通会话读出去。
 */
internal object AgentReadableScopes {

    /** 一次装配出的快照：会话集合与事实查询共用同一批 DAO 结果。 */
    internal data class Snapshot(
        val scope: AgentReadableScope,
        val chats: List<ChatEntity>,
    )

    suspend fun forUser(ports: AgentToolPorts): AgentReadableScope = forDatabase(ports.database)

    suspend fun forDatabase(database: AppDatabase): AgentReadableScope = snapshot(database).scope

    suspend fun snapshot(database: AppDatabase): Snapshot = withContext(Dispatchers.IO) {
        try {
            val secretChatIds = database.chatDao().listSecretChatIds()
            val lockedChatIds = database.chatLockDao().listLockedChatIds()
            val allChats = database.chatDao().getAllChatsDirect()
            val secretPeerIds = AgentSecretPeerPolicy.secretPeerIds(
                allChats
                    .filter { AgentSecretPeerPolicy.isSecretChat(it.chatType) }
                    .map { it.participantIds }
            )
            val scope = AgentReadableScope.fromFacts(
                secretChatIds = secretChatIds,
                lockedChatIds = lockedChatIds,
                unlockChecker = ChatLockSession::isUnlocked,
                secretPeerIds = secretPeerIds,
            )
            Snapshot(scope, allChats.filter { scope.allowsChat(it.id) })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Snapshot(AgentReadableScope.denyAll(), emptyList())
        }
    }
}
