package com.maodouchat.ai.agent

import android.content.Context
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.local.entity.toModel
import com.maodouchat.domain.messaging.AgentToolReceiptPolicy
import com.maodouchat.domain.messaging.AgentToolReceiptStore
import com.maodouchat.domain.messaging.ToolReceipt

/**
 * 回执台账的 Room 实现：走与会话存储同一条 `LocalAiRoomAccess` 桥，
 * 进程被杀也不会丢——这正是「恢复后不重复执行」成立的前提。
 * 没有登录用户时不落盘（返回空、丢弃写入），不能跨账号串数据。
 */
internal class AgentToolReceiptRoomStore(
    private val context: Context,
    private val ownerUserId: String
) : AgentToolReceiptStore {

    override suspend fun find(turnKey: String, fingerprint: String): ToolReceipt? {
        if (ownerUserId.isBlank()) return null
        return runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .findBlocking(ownerUserId, turnKey, fingerprint)?.toModel()
            }
        }.getOrNull()
    }

    override suspend fun record(receipt: ToolReceipt) {
        if (ownerUserId.isBlank()) return
        runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .upsertBlocking(receipt.toEntity(ownerUserId))
            }
        }
    }

    override suspend fun pendingApprovals(turnKey: String): List<ToolReceipt> {
        if (ownerUserId.isBlank()) return emptyList()
        return runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .pendingApprovalsBlocking(ownerUserId, turnKey).map { it.toModel() }
            }
        }.getOrDefault(emptyList())
    }

    fun clearTurn(turnKey: String) {
        if (ownerUserId.isBlank()) return
        runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .clearTurnBlocking(ownerUserId, turnKey)
            }
        }
    }

    /** 同步写入（主线程上的拒绝/恢复路径用），落库仍走 IO 线程。 */
    fun recordBlocking(receipt: ToolReceipt) {
        if (ownerUserId.isBlank()) return
        runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentToolReceiptDao()
                    .upsertBlocking(receipt.toEntity(ownerUserId))
            }
        }
    }

    companion object {
        /** 轮次键：会话 id + 第几条用户消息。重启后用户消息条数不变，所以键稳定。 */
        fun turnKey(sessionId: String, userMessageCount: Int): String =
            "$sessionId#${userMessageCount.coerceAtLeast(0)}"

        /** 从（会话 id, 消息列表）推轮次键，恢复与写入两侧同一口径。 */
        fun turnKeyFor(sessionId: String, messages: List<com.maodouchat.domain.messaging.AgentChatMessage>): String =
            turnKey(sessionId, messages.count { it.role == "user" })

        /** 指纹口径在 domain，这里只透出，避免两处各写一份。 */
        fun fingerprint(toolName: String, argumentsJson: String): String =
            AgentToolReceiptPolicy.fingerprint(toolName, argumentsJson)
    }
}
