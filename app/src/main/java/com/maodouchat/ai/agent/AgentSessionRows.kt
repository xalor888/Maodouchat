package com.maodouchat.ai.agent

import com.maodouchat.data.local.entity.AgentSessionEntity
import com.maodouchat.data.local.entity.encodeAgentMessages
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.domain.messaging.AgentSession

/**
 * 把内存会话拍平成 Room 行。
 *
 * 两条规则只在存储层成立，因为会话对象由 `MaodouAgentService` 整体替换：
 * - `updatedAt` 只在消息正文变化时前移，重命名/重新保存不会把所有会话顶到最前；
 * - `titleOverride` 是用户重命名的标题，`replaceAllBlocking` 整表重写时必须原样带回，
 *   否则下一次发消息的自动标题会把它冲掉。
 */
internal object AgentSessionRows {

    fun build(
        existing: List<AgentSessionEntity>,
        sessions: List<AgentSession>,
        ownerUserId: String,
        now: Long
    ): List<AgentSessionEntity> {
        val storedById = existing.associateBy { it.id }
        return sessions.mapIndexed { index, session ->
            val stored = storedById[session.id]
            val messagesJson = encodeAgentMessages(session.messages)
            val updatedAt = when {
                stored == null -> now
                stored.messagesJson != messagesJson -> now
                else -> maxOf(stored.updatedAt, session.updatedAt, session.createdAt)
            }
            session.toEntity(
                ownerUserId = ownerUserId,
                sortOrder = index,
                titleOverride = stored?.titleOverride.orEmpty(),
                activityAt = updatedAt
            )
        }
    }
}
