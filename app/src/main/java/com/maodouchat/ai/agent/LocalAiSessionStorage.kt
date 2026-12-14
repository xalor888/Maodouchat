package com.maodouchat.ai.agent

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.data.local.entity.toModel
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.AgentSessionCodec
import com.maodouchat.domain.messaging.AgentSessionTitlePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable

// 会话簇：最近会话列表的读写与 JSON 编解码。
// 后端已由加密 prefs JSON 迁入 Room `agent_sessions` 表（v41）：读写经
// LocalAiRoomAccess 桥到 Dispatchers.IO，同步 API 与调用方一律不变。
// Room 为空且旧 prefs 仍有数据时读路径回退旧 prefs（导入失败不丢数据），
// 写成功后删旧键；保留上限 12 条的规则不变。
internal object LocalAiSessionStorage {
    /** 测试可注入：量化用例与写量断言用内存 Room，不碰真实加密库。 */
    internal val defaultDatabaseProvider: (Context) -> AppDatabase = { context ->
        LocalAiRoomAccess.database(context)
    }
    internal var databaseProvider: (Context) -> AppDatabase = defaultDatabaseProvider

    /** 测试可注入：账号隔离由生产 TokenManager 提供，用例里换成固定 owner。 */
    internal val defaultOwnerProvider: (Context) -> String = { context ->
        LocalAiRoomAccess.ownerUserId(context)
    }
    internal var ownerProvider: (Context) -> String = defaultOwnerProvider

    /** 测试可注入：旧 prefs 一次性迁移在用例里换成空实现，避免打开真实加密库。 */
    internal var migrate: (Context, String) -> Unit = { context, ownerUserId ->
        LocalAiRoomAccess.migrateIfNeeded(context, ownerUserId)
    }

    /** 测试可注入写钩子：在真正的磁盘写前后做慢放/闸门，验证主线程不被占用、写的是快照。 */
    internal var writeHook: (() -> Unit)? = null

    /** 测试可注入：记录「一次回复写了几行、有没有整表删」，生产里保持零开销。 */
    internal var writeProbe: ((oneRowUpsert: Boolean, replacedAll: Boolean) -> Unit)? = null

    fun loadSessions(context: Context): List<AgentSession> {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return emptyList()
        migrate(context, ownerUserId)
        val room = runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentSessionDao()
                    .sessionsForOwnerBlocking(ownerUserId).mapNotNull { it.toModel() }
            }
        }.getOrNull().orEmpty()
        if (room.isNotEmpty()) return room
        return legacySessions(context)
    }

    fun saveSessions(context: Context, sessions: List<AgentSession>) {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return
        migrate(context, ownerUserId)
        val recent = AgentSessionCodec.retainRecent(sessions)
        if (!writeSessions(context, ownerUserId, recent)) {
            writeLegacySessions(context, recent)
        }
    }

    /**
     * 增量写：只 upsert 变化的那一个会话（不删其余行）。
     *
     * 每次回复结束都会落盘；整表 replaceAll 是 O(全部会话全部消息)，
     * 会话越长卡得越久。全量路径保留给导入/删除/迁移等真正需要全量的场景。
     */
    suspend fun saveSession(context: Context, session: AgentSession) {
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return
        migrate(context, ownerUserId)
        val written = withContext(Dispatchers.IO) {
            runCatching {
                writeHook?.invoke()
                databaseProvider(context).agentSessionDao()
                    .upsertOneBlocking(ownerUserId, session.toEntity(ownerUserId, sortOrder = 0))
                writeProbe?.invoke(true, false)
                true
            }.getOrDefault(false)
        }
        if (!written) {
            // Room 不可用时退回旧 prefs 快照，保证这一轮不丢；不删旧键（那里可能还有
            // 未迁移的其它会话，删了就是全量路径才敢做的事）。
            withContext(Dispatchers.IO) { upsertLegacy(context, session) }
        }
    }

    /** 重命名：只改 titleOverride，不动自动标题与消息，也不会把会话顶到最前。 */
    fun renameSession(context: Context, id: String, title: String): Boolean {
        val trimmed = title.trim().take(AgentSessionTitlePolicy.MAX_CUSTOM_TITLE_CHARS)
        if (trimmed.isEmpty()) return false
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return false
        migrate(context, ownerUserId)
        return runCatching {
            LocalAiRoomAccess.onDb {
                databaseProvider(context).agentSessionDao()
                    .updateTitleOverrideBlocking(ownerUserId, id, trimmed) > 0
            }
        }.getOrDefault(false)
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
        val ownerUserId = ownerProvider(context)
        if (ownerUserId.isBlank()) return false
        migrate(context, ownerUserId)
        val rowsDeleted = runCatching {
            LocalAiRoomAccess.onDb {
                purgeSessionRows(databaseProvider(context), ownerUserId, id)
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
                val dao = databaseProvider(context).agentSessionDao()
                val rows = AgentSessionRows.build(
                    existing = dao.sessionsForOwnerBlocking(ownerUserId),
                    sessions = sessions,
                    ownerUserId = ownerUserId,
                    now = System.currentTimeMillis()
                )
                dao.replaceAllBlocking(ownerUserId, rows)
            }
            writeProbe?.invoke(false, true)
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

    private fun upsertLegacy(context: Context, session: AgentSession) {
        val legacy = legacySessions(context)
        val next = if (legacy.any { it.id == session.id }) {
            legacy.map { if (it.id == session.id) session else it }
        } else {
            legacy + session
        }
        writeLegacySessions(context, next)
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
