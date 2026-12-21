package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.UserSyncPoints
import com.maodouchat.server.db.serverTransaction
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.max
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/**
 * 统一用户事件类型枚举常量（Phase 4 `user_pts`）。
 *
 * - [MESSAGE]：私聊消息事件，为收发双方各写 1 行（O(1)）。
 * - [GROUP_MESSAGE]：群聊/频道消息事件，仅写 1 行（`user_id = "*"`），读取时按 `chat_participants` 过滤（O(1)）。
 * - [PRESENCE]：预留给在线状态变更事件（本切片不生产）。
 * - [CONVERSATION]：预留给会话元数据/成员变更事件（本切片不生产）。
 */
object UserEventKind {
    const val MESSAGE = "MESSAGE"
    const val GROUP_MESSAGE = "GROUP_MESSAGE"
    const val PRESENCE = "PRESENCE"
    const val CONVERSATION = "CONVERSATION"
}

/** 共享群消息事件在 `user_events.user_id` 中使用的哨兵作用域标识。 */
const val GROUP_EVENT_SCOPE_USER_ID = "*"

@Serializable
data class UserSyncEvent(
    val pts: Long,
    val kind: String,
    val conversationId: String? = null,
    val payloadRef: String? = null,
    val createdAt: Long,
)

@Serializable
data class UserSyncEventsPage(
    val events: List<UserSyncEvent>,
    /**
     * 游标推进值：
     * - 当 `hasMore == true` 时等于本页最后一条事件的 `pts`（可直接传作下次请求的 `since`，不丢事件）；
     * - 当 `hasMore == false` 且未按会话过滤时等于用户当前最大可见 `pts`；
     * - 当 `hasMore == false` 且指定了 `conversationFilter` 时等于本页末条 `pts` 或入参 `sincePts`，
     *   避免跳过其他会话的未拉取事件。
     */
    val nextPts: Long,
    val hasMore: Boolean,
)

@Serializable
data class UserSyncAckRequest(
    val pts: Long,
)

@Serializable
data class UserSyncAckResponse(
    val pts: Long,
)

/**
 * 在调用方已打开的数据库事务内写入 O(1) 扇出的消息同步事件：
 * - 群聊/频道（`isGroup == true`）：仅写 1 条 `user_id = "*"`、`kind = "GROUP_MESSAGE"` 的共享事件，
 *   所有当前成员在拉取时通过 `chat_participants` 过滤可见，避免大群 O(N) 写放大；
 * - 私聊（`isGroup == false`）：按去重参与者列表（通常为收发双方共 2 人）各写 1 条 `kind = "MESSAGE"` 事件。
 *
 * 注意：`user_events` 仅保存事件序号与指针 `payload_ref = messageId`，不保存任何明文或密文。
 * 密文投递仍由 `messaging_v2_envelopes` 按设备完成。
 */
fun recordMessageSyncEventsInTx(
    isGroup: Boolean,
    conversationId: String,
    messageId: String,
    participantUserIds: Collection<String>,
    nowMs: Long,
) {
    if (isGroup) {
        insertUserEventInTx(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.GROUP_MESSAGE,
            conversationId = conversationId,
            payloadRef = messageId,
            nowMs = nowMs,
        )
        return
    }
    participantUserIds
        .asSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .forEach { participantId ->
            insertUserEventInTx(
                userId = participantId,
                kind = UserEventKind.MESSAGE,
                conversationId = conversationId,
                payloadRef = messageId,
                nowMs = nowMs,
            )
        }
}

private fun insertUserEventInTx(
    userId: String,
    kind: String,
    conversationId: String?,
    payloadRef: String?,
    nowMs: Long,
): Long {
    val inserted = UserEvents.insert {
        it[UserEvents.userId] = userId
        it[UserEvents.kind] = kind
        it[UserEvents.conversationId] = conversationId
        it[UserEvents.payloadRef] = payloadRef
        it[UserEvents.createdAt] = nowMs
    }
    return inserted[UserEvents.id]
}

/**
 * 统一用户事件流与每设备同步游标仓储（Phase 4 `user_pts`）。
 *
 * 所有公开方法通过 [serverTransaction] 执行，显式绑定当前默认数据库。
 */
class UserSyncRepository(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * 插入一条事件到 `user_events`，并返回服务端分配的单调递增 `pts`（即自增主键 `id`）。
     *
     * 群聊共享事件请传 `userId = GROUP_EVENT_SCOPE_USER_ID`、`kind = UserEventKind.GROUP_MESSAGE`。
     */
    suspend fun recordEvent(
        userId: String,
        kind: String,
        conversationId: String? = null,
        payloadRef: String? = null,
        nowMs: Long = clock(),
    ): Long = serverTransaction {
        insertUserEventInTx(
            userId = userId,
            kind = kind,
            conversationId = conversationId,
            payloadRef = payloadRef,
            nowMs = nowMs,
        )
    }

    /**
     * 按 `pts` 升序拉取指定用户可见的增量事件（`id > sincePts`）。
     *
     * 可见范围包括：
     * 1. 该用户专属事件（`user_id = userId`）；
     * 2. 该用户当前所在群/频道的共享群消息事件
     *    （`user_id = "*" AND kind = "GROUP_MESSAGE" AND conversation_id IN memberChatIds`）。
     *
     * 若提供 [conversationFilter]，则仅返回该会话的事件，且非成员无法读取他人群会话事件。
     * `deviceId` 保留用于后续设备级过滤/审计扩展。
     */
    suspend fun eventsSince(
        userId: String,
        deviceId: Int,
        sincePts: Long,
        limit: Int = DEFAULT_SYNC_LIMIT,
        conversationFilter: String? = null,
    ): UserSyncEventsPage = serverTransaction {
        @Suppress("UNUSED_VARIABLE")
        val targetDeviceId = deviceId
        val cursor = sincePts.coerceAtLeast(0L)
        val safeLimit = limit.coerceIn(1, MAX_SYNC_LIMIT)
        val memberChatIds = memberChatIdsInTx(userId)

        val visibilityPredicate = visibilityPredicate(
            userId = userId,
            memberChatIds = memberChatIds,
            conversationFilter = conversationFilter,
        )
        val rows = UserEvents
            .selectAll()
            .where { (UserEvents.id greater cursor) and visibilityPredicate }
            .orderBy(UserEvents.id to SortOrder.ASC)
            .limit(safeLimit + 1)
            .toList()

        val hasMore = rows.size > safeLimit
        val page = rows.take(safeLimit).map { row ->
            UserSyncEvent(
                pts = row[UserEvents.id],
                kind = row[UserEvents.kind],
                conversationId = row[UserEvents.conversationId],
                payloadRef = row[UserEvents.payloadRef],
                createdAt = row[UserEvents.createdAt],
            )
        }
        val nextPts = when {
            hasMore -> page.last().pts
            conversationFilter != null -> page.lastOrNull()?.pts ?: cursor
            else -> currentPtsInTx(userId, memberChatIds)
        }
        UserSyncEventsPage(
            events = page,
            nextPts = nextPts,
            hasMore = hasMore,
        )
    }

    /**
     * 读取指定设备当前已持久化的同步游标 `pts`；尚无记录时返回 `0`。
     */
    suspend fun syncPoint(userId: String, deviceId: Int): Long = serverTransaction {
        UserSyncPoints
            .select(UserSyncPoints.pts)
            .where {
                (UserSyncPoints.userId eq userId) and (UserSyncPoints.deviceId eq deviceId)
            }
            .firstOrNull()
            ?.get(UserSyncPoints.pts)
            ?: 0L
    }

    /**
     * 单调推进指定设备的同步游标（只增不减，`max(existing, pts)`），返回推进后的当前值。
     */
    suspend fun advanceSyncPoint(
        userId: String,
        deviceId: Int,
        pts: Long,
        nowMs: Long = clock(),
    ): Long {
        val candidate = pts.coerceAtLeast(0L)
        repeat(2) { attempt ->
            try {
                return serverTransaction {
                    val existing = UserSyncPoints
                        .selectAll()
                        .where {
                            (UserSyncPoints.userId eq userId) and (UserSyncPoints.deviceId eq deviceId)
                        }
                        .forUpdate()
                        .firstOrNull()
                    if (existing == null) {
                        UserSyncPoints.insert {
                            it[UserSyncPoints.userId] = userId
                            it[UserSyncPoints.deviceId] = deviceId
                            it[UserSyncPoints.pts] = candidate
                            it[UserSyncPoints.updatedAt] = nowMs
                        }
                        return@serverTransaction candidate
                    }
                    val current = existing[UserSyncPoints.pts]
                    if (candidate <= current) {
                        return@serverTransaction current
                    }
                    UserSyncPoints.update({
                        (UserSyncPoints.userId eq userId) and (UserSyncPoints.deviceId eq deviceId)
                    }) {
                        it[UserSyncPoints.pts] = candidate
                        it[UserSyncPoints.updatedAt] = nowMs
                    }
                    candidate
                }
            } catch (e: ExposedSQLException) {
                if (attempt == 0 && e.sqlState == "23505") {
                    // 并发首次 ACK 同时插入主键冲突：回滚后重开事务走 SELECT FOR UPDATE 单调比较。
                    return@repeat
                }
                throw e
            }
        }
        error("advanceSyncPoint exhausted retry")
    }

    /**
     * 返回指定用户当前可见的最大事件序号 `pts`；无任何可见事件时返回 `0`。
     */
    suspend fun currentPts(userId: String): Long = serverTransaction {
        currentPtsInTx(userId, memberChatIdsInTx(userId))
    }

    private fun memberChatIdsInTx(userId: String): Set<String> =
        ChatParticipants
            .select(ChatParticipants.chatId)
            .where { ChatParticipants.userId eq userId }
            .mapTo(linkedSetOf()) { it[ChatParticipants.chatId] }

    private fun currentPtsInTx(userId: String, memberChatIds: Set<String>): Long {
        val maxIdExpr = UserEvents.id.max()
        val predicate = visibilityPredicate(
            userId = userId,
            memberChatIds = memberChatIds,
            conversationFilter = null,
        )
        return UserEvents
            .select(maxIdExpr)
            .where { predicate }
            .firstOrNull()
            ?.get(maxIdExpr)
            ?: 0L
    }

    private fun visibilityPredicate(
        userId: String,
        memberChatIds: Set<String>,
        conversationFilter: String?,
    ): Op<Boolean> {
        val directPredicate: Op<Boolean> = if (conversationFilter != null) {
            (UserEvents.userId eq userId) and (UserEvents.conversationId eq conversationFilter)
        } else {
            UserEvents.userId eq userId
        }
        val groupChatIds = if (conversationFilter != null) {
            if (conversationFilter in memberChatIds) setOf(conversationFilter) else emptySet()
        } else {
            memberChatIds
        }
        if (groupChatIds.isEmpty()) {
            return directPredicate
        }
        val groupPredicate = (UserEvents.userId eq GROUP_EVENT_SCOPE_USER_ID) and
            (UserEvents.kind eq UserEventKind.GROUP_MESSAGE) and
            (UserEvents.conversationId inList groupChatIds)
        return directPredicate or groupPredicate
    }

    companion object {
        const val DEFAULT_SYNC_LIMIT = 100
        const val MAX_SYNC_LIMIT = 500
    }
}
