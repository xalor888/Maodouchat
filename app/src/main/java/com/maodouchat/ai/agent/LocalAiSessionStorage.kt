package com.maodouchat.ai.agent

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.local.entity.toModel
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import java.util.concurrent.Callable

// 会话簇：最近会话列表的读写与 JSON 编解码。
// 后端已由加密 prefs JSON 迁入 Room `agent_sessions` 表（v41）：读写经
// LocalAiRoomAccess 桥到 Dispatchers.IO，同步 API 与调用方一律不变。
// Room 为空且旧 prefs 仍有数据时读路径回退旧 prefs（导入失败不丢数据），
// 写成功后删旧键；保留上限 12 条的规则不变。
internal object LocalAiSessionStorage {
    fun loadSessions(context: Context): List<AgentSession> {
        val ownerUserId = LocalAiRoomAccess.ownerUserId(context)
        if (ownerUserId.isBlank()) return emptyList()
        LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
        val room = runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentSessionDao()
                    .sessionsForOwnerBlocking(ownerUserId).mapNotNull { it.toModel() }
            }
        }.getOrNull().orEmpty()
        if (room.isNotEmpty()) return room
        return legacySessions(context)
    }

    fun saveSessions(context: Context, sessions: List<AgentSession>) {
        val ownerUserId = LocalAiRoomAccess.ownerUserId(context)
        if (ownerUserId.isBlank()) return
        LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
        val recent = AgentSessionCodec.retainRecent(sessions)
        if (!writeSessions(context, ownerUserId, recent)) {
            writeLegacySessions(context, recent)
        }
    }

    internal fun parseSessions(raw: String): List<AgentSession> =
        AgentSessionCodec.parseSessions(raw)

    internal fun encodeSessions(list: List<AgentSession>): String =
        AgentSessionCodec.encodeSessions(list)

    /**
     * 删除一个 AI 会话：会话行（含消息与工具回执）与它产生的审计行在同一事务里清掉。
     * 旧 prefs 里仍有该会话时一并改写，避免 Room 为空时删不掉的历史克隆。
     */
    fun deleteSession(context: Context, id: String): Boolean {
        val ownerUserId = LocalAiRoomAccess.ownerUserId(context)
        if (ownerUserId.isBlank()) return false
        LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
        val rowsDeleted = runCatching {
            LocalAiRoomAccess.onDb {
                purgeSessionRows(LocalAiRoomAccess.database(context), ownerUserId, id)
            }
        }.getOrDefault(false)
        val legacy = legacySessions(context)
        val legacyHadSession = legacy.any { it.id == id }
        if (legacyHadSession) {
            writeLegacySessions(context, legacy.filterNot { it.id == id })
        }
        return rowsDeleted || legacyHadSession
    }

    internal fun purgeSessionRows(database: AppDatabase, ownerUserId: String, id: String): Boolean =
        database.runInTransaction(
            Callable {
                val sessions = database.agentSessionDao().deleteSessionBlocking(ownerUserId, id)
                val audits = database.agentToolAuditDao().deleteForSessionBlocking(ownerUserId, id)
                val approvals = database.agentPendingApprovalDao().deleteForSessionBlocking(ownerUserId, id)
                sessions > 0 || audits > 0 || approvals > 0
            }
        )

    private fun writeSessions(context: Context, ownerUserId: String, sessions: List<AgentSession>): Boolean =
        runCatching {
            LocalAiRoomAccess.onDb {
                LocalAiRoomAccess.database(context).agentSessionDao()
                    .replaceAllBlocking(ownerUserId, sessions.mapIndexed { index, s -> s.toEntity(ownerUserId, index) })
            }
            LocalAiStorePrefs.prefs(context)?.edit {
                remove(LocalAiStorePrefs.scoped(context, LocalAiStorePrefs.KEY_SESSIONS))
            }
            true
        }.getOrDefault(false)

    private fun legacySessions(context: Context): List<AgentSession> {
        val raw = LocalAiStorePrefs.prefs(context)
            ?.getString(LocalAiStorePrefs.scoped(context, LocalAiStorePrefs.KEY_SESSIONS), "[]").orEmpty()
        return parseSessions(raw)
    }

    private fun writeLegacySessions(context: Context, sessions: List<AgentSession>) {
        LocalAiStorePrefs.prefs(context)?.edit {
            putString(
                LocalAiStorePrefs.scoped(context, LocalAiStorePrefs.KEY_SESSIONS),
                encodeSessions(AgentSessionCodec.retainRecent(sessions))
            )
        }
    }
}
