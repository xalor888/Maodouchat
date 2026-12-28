package com.maodouchat.server.repository

import com.maodouchat.server.db.UserEvents
import com.maodouchat.server.db.UserSyncPoints
import com.maodouchat.server.db.serverTransaction
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

/**
 * 统一用户事件类型枚举常量（Phase 4 `user_pts`）。
 *
 * - [MESSAGE]：私聊消息事件，为收发双方各写 1 行（O(1)）。
 * - [GROUP_MESSAGE]：群聊/频道消息事件，仅写 1 行（`user_id = "*"`），读取时按 `chat_participants` 过滤（O(1)）。
 * - [PRESENCE]：用户在线状态变更事件，仅写给该用户本人（`user_id = userId`、`conversation_id = null`），
 *   并在写入侧做「状态翻转 + 最短间隔节流」（见 [PRESENCE_EVENT_MIN_INTERVAL_MS]）。
 * - [CONVERSATION]：会话元数据/成员变更事件。群/频道共享变更使用群哨兵（`user_id = "*"`），
 *   读取时与 [GROUP_MESSAGE] 一并按 `chat_participants` 过滤可见（O(1) 扇出，方案 (a)）；
 *   私聊共享策略或个人会话偏好（如置顶/归档/免打扰）按目标用户写入专属行。
 */
object UserEventKind {
    const val MESSAGE = "MESSAGE"
    const val GROUP_MESSAGE = "GROUP_MESSAGE"
    const val PRESENCE = "PRESENCE"
    const val CONVERSATION = "CONVERSATION"

    /**
     * 频道帖子收到新评论（B7）。
     *
     * 该事件只写给**频道 OWNER/ADMIN**（且排除评论作者本人），`conversationId` 为频道 id、
     * `payloadRef` 为评论 id。它是「用户专属事件」，因此按 [com.maodouchat.server.repository.UserSyncRepository]
     * 的可见性规则（rule 1）即可被该用户拉到，无需改动查询或迁移。
     */
    const val CHANNEL_COMMENT = "CHANNEL_COMMENT"

    /**
     * 当前用户某频道的发布者署名设置变更。
     *
     * 仅写给设置所属用户本人，`conversationId` = 频道 id、`payloadRef` = 最新单调版本号字符串。
     */
    const val CHANNEL_PUBLISHER_SETTINGS = "CHANNEL_PUBLISHER_SETTINGS"
}

/**
 * 统一用户事件 `payloadRef` 外部契约常量（Phase 4）。
 *
 * 客户端可通过 `payloadRef` 区分事件子类型；字符串为稳定契约，请勿随意改名。
 *
 * **实现现状（避免误读）**：这些字面量目前**只在服务端定义**，`core` 侧还没有对应常量，
 * 客户端也尚未按 `payloadRef` 分支处理（`grep -r membership_changed app/src/main` 为空）。
 * 也就是说本注释描述的是**协议能力**，不是"客户端已实现"。若要支持"成员变更提示"等 UI，
 * 需要先在 `core` 增加对齐常量（可复用 `scripts/check-event-kind-alignment.py` 的校验思路）
 * 再接客户端解析。
 * - [MEMBERSHIP_CHANGED]：群/频道成员变更（加入、移出、退群、角色变更、群主转让、加自有 Bot、邀请入群/订阅）。
 * - [METADATA_CHANGED]：会话/群元数据变更（群改名、公告、人数上限、头像、禁言、头衔/群昵称、频道 @username、
 *   个人会话设置置顶/归档/免打扰/标未读、1:1 阅后即焚策略等）。
 * - [PRESENCE]：用户在线状态变更（`conversationId = null`，仅作轻量同步刷新指针，不承载 online 布尔值）。
 * - [CREATED]：会话刚刚创建（新私聊/密聊写双方各 1 条专属事件，新群/频道写 1 条哨兵事件）。
 *   此前创建会话不写事件，导致「A 新建与 B 的会话」时 B 的同步流永远学不到这个会话；
 *   该常量补齐这条链路（`ConversationCreationService.create` / `createPairedConversationInTx`）。
 */
object UserEventPayloadRef {
    const val MEMBERSHIP_CHANGED = "membership_changed"
    const val METADATA_CHANGED = "metadata_changed"
    const val PRESENCE = "presence"
    const val CREATED = "created"
}

/** 共享群事件（[GROUP_SCOPED_EVENT_KINDS]）在 `user_events.user_id` 中使用的哨兵作用域标识。 */
const val GROUP_EVENT_SCOPE_USER_ID = "*"

/**
 * 同一用户相邻两条 [UserEventKind.PRESENCE] 事件的最短间隔（毫秒）。
 *
 * 仅当 `Users.isOnline` 发生真实翻转且距该用户上一条 `PRESENCE` 事件满 30 秒时才写入，
 * 避免断线重连抖动或客户端 `PRESENCE` 控制帧（每用户 60/min）造成 `user_events` 写放大。
 */
const val PRESENCE_EVENT_MIN_INTERVAL_MS = 30_000L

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
     * 群聊共享事件请传 `userId = GROUP_EVENT_SCOPE_USER_ID`，`kind` 为
     * [UserEventKind.GROUP_MESSAGE] 或 [UserEventKind.CONVERSATION]。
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

    suspend fun recordEvents(
        userIds: Collection<String>,
        kind: String,
        conversationId: String? = null,
        payloadRef: String? = null,
        nowMs: Long = clock(),
    ): Int {
        val normalized = normalizeDistinctUserIds(userIds)
        if (normalized.isEmpty()) return 0
        return serverTransaction {
            batchInsertUserEventsInTx(
                userIds = normalized,
                kind = kind,
                conversationId = conversationId,
                payloadRef = payloadRef,
                nowMs = nowMs,
            )
        }
    }

    /**
     * 按 `pts` 升序拉取指定用户可见的增量事件（`id > sincePts`）。
     *
     * 可见范围包括：
     * 1. 该用户专属事件（`user_id = userId`）；
     * 2. 该用户当前所在群/频道且发生于入群时间（含）之后的共享群事件
     *    （`user_id = "*" AND kind IN ("GROUP_MESSAGE", "CONVERSATION") AND EXISTS (SELECT 1 FROM chat_participants WHERE user_id = userId AND chat_id = user_events.conversation_id AND user_events.created_at >= chat_participants.joined_at)`）。
     *
     * 若提供 [conversationFilter]，则仅返回该会话的事件（`conversation_id = null` 的如 `PRESENCE` 事件会被排除），
     * 且非成员无法读取他人群会话的哨兵事件。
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

        val visibilityPredicate = userSyncVisibilityPredicate(
            userId = userId,
            conversationFilter = conversationFilter,
        )
        val rows = UserEvents
            .selectAll()
            .where { (UserEvents.id greater cursor) and visibilityPredicate }
            .orderBy(UserEvents.id to SortOrder.ASC)
            .limit(safeLimit + 1)
            .toList()

        val hasMore = rows.size > safeLimit
        val page = rows.take(safeLimit).map { it.toUserSyncEvent() }
        val nextPts = when {
            hasMore -> page.last().pts
            conversationFilter != null -> page.lastOrNull()?.pts ?: cursor
            page.isNotEmpty() -> page.last().pts
            else -> currentUserPtsInTx(userId)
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
        currentUserPtsInTx(userId)
    }

    /**
     * 分批清理 `created_at < cutoffMs` 的 `user_events` 过期事件，返回累计删除行数。
     *
     * **分批策略**：每批最多按 `id` 升序选取 [batchSize]（默认 [DEFAULT_PURGE_BATCH_SIZE] = 1000，
     * 范围 `1..[MAX_PURGE_BATCH_SIZE]`）条过期记录主键并在独立短事务内按主键批量删除，
     * 循环直到查出的待删主键数小于 [batchSize]（或为空），避免单条大 `DELETE` 长时间持锁。
     *
     * **同步水位安全护栏**：`user_sync_points` 记录各设备已消费并 ACK 的 `pts` 水位。
     * 若某台长期离线设备的 `pts` 对应的早期事件被本方法清理，客户端下次携带 `since=pts`
     * 拉取时会「跳过」已清理区间，仅返回仍保留在窗口内的后续事件——这是预期语义：
     * `user_events` 只是短生命周期的事件指针，E2EE 消息密文仍由设备信箱
     * （`messaging_v2_envelopes`）独立投递。
     * 调用方必须保证保留窗口（默认 `ServerConfig.userEventRetentionDays` = 30 天）
     * 显著大于客户端正常离线时间。
     */
    suspend fun purgeEventsOlderThan(
        cutoffMs: Long,
        batchSize: Int = DEFAULT_PURGE_BATCH_SIZE,
    ): Int {
        require(batchSize in 1..MAX_PURGE_BATCH_SIZE) {
            "batchSize must be in 1..$MAX_PURGE_BATCH_SIZE"
        }
        var totalDeleted = 0
        while (true) {
            val (fetchedCount, batchDeleted) = serverTransaction {
                val staleIds = UserEvents
                    .select(UserEvents.id)
                    .where { UserEvents.createdAt less cutoffMs }
                    .orderBy(UserEvents.id to SortOrder.ASC)
                    .limit(batchSize)
                    .map { it[UserEvents.id] }
                if (staleIds.isEmpty()) {
                    0 to 0
                } else {
                    staleIds.size to UserEvents.deleteWhere { UserEvents.id inList staleIds }
                }
            }
            totalDeleted += batchDeleted
            if (fetchedCount < batchSize) {
                break
            }
        }
        return totalDeleted
    }

    companion object {
        const val DEFAULT_SYNC_LIMIT = 100
        const val MAX_SYNC_LIMIT = 500
        const val DEFAULT_PURGE_BATCH_SIZE = 1_000
        const val MAX_PURGE_BATCH_SIZE = 5_000
    }
}
