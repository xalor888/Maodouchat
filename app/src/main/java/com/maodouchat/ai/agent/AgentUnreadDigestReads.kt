package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.AiContextMessage
import com.maodouchat.domain.messaging.UnreadDigest

/**
 * 未读摘要的取数适配层：实际范围 / 预算 / 审计在 [AgentInboxReads]，
 * 这里只把共享快照折成摘要需要的形状。
 */
internal object AgentUnreadDigestReads {

    sealed interface Result {
        data class Ready(val digest: UnreadDigest) : Result

        /** 读范围事实取不到（DAO 失败等）；调用方必须报错，不能当成「没有未读」。 */
        data object Unavailable : Result
    }

    suspend fun collect(database: AppDatabase, ownerUserId: String): Result =
        when (val result = AgentInboxReads.collect(database, ownerUserId)) {
            AgentInboxReads.Result.Unavailable -> Result.Unavailable
            is AgentInboxReads.Result.Ready -> {
                val snapshot = result.snapshot
                Result.Ready(
                    UnreadDigest(
                        chats = snapshot.chats,
                        contextMessages = snapshot.lines.map {
                            AiContextMessage(sender = "${it.chatTitle}/${it.sender}", text = it.text)
                        },
                        totalUnread = snapshot.totalUnread,
                        includedMessages = snapshot.includedMessages,
                        truncated = snapshot.truncated,
                    )
                )
            }
        }
}
