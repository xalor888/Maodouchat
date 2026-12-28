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
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.exists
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

/** 允许通过群哨兵 `user_id = "*"` 扇出并在读取端按 `chat_participants` 过滤的事件类型。 */
private val GROUP_SCOPED_EVENT_KINDS = listOf(
    UserEventKind.GROUP_MESSAGE,
    UserEventKind.CONVERSATION,
)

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

/**
 * 在调用方已打开的数据库事务内写入 Bot/系统**新增可见服务消息**的统一同步事件（O(1) 扇出）。
 *
 * 与 [recordMessageSyncEventsInTx] 的语义差异：
 * - [recipientUserIds] 必须是**已按拉黑/排除规则与实际投递资格过滤后的收件人集合**
 *   （不含发送方 Bot、不含被拉黑/被排除用户、不含非成员），不得传入全量 `chat_participants`；
 *   当集合为空时直接跳过，不写入任何事件（包括群哨兵）。
 * - **私聊**（`isGroup == false`）：委托 [recordMessageSyncEventsInTx] 按去重 [recipientUserIds]
 *   各写 1 条 `kind = "MESSAGE"` 事件（`payload_ref = messageId`），被拉黑/被排除用户不会产生事件行，
 *   因此无法在 `eventsSince` 中看到指针。
 * - **群聊/频道**（`isGroup == true`）：在至少存在 1 名实际收件人时，委托 [recordMessageSyncEventsInTx]
 *   仅写 1 条 `user_id = "*"`、`kind = "GROUP_MESSAGE"` 哨兵事件（`conversation_id = conversationId`、
 *   `payload_ref = messageId`），保持 O(1) 写扇出。
 *   **群哨兵语义边界**：因 `user_events` 无 `sender_id` 与排除名单且读路径仅按 `chat_participants`
 *   过滤 `user_id = "*"` 行，当群内**部分**成员拉黑 Bot 而仍有其他可投递成员时，共享哨兵仅作为
 *   唤醒 V2 inbox 的无内容指针仍会对在群成员可见；被拉黑成员在 `messaging_v2_envelopes` 中无信封，
 *   不会拿到消息内容。若群内无人可投递则不写哨兵行。
 * - **仅用于新增可见消息**：编辑/删除/表情回应等 `EVENT` 类变更（`enqueueServiceEvent` /
 *   `ServiceMessageMutations`）不得调用本函数，避免客户端按指针拉取时拿不到对应消息内容。
 */
fun recordServiceMessageSyncEventsInTx(
    isGroup: Boolean,
    conversationId: String,
    messageId: String,
    recipientUserIds: Collection<String>,
    nowMs: Long,
) {
    val normalizedRecipients = recipientUserIds
        .asSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    if (normalizedRecipients.isEmpty()) return
    recordMessageSyncEventsInTx(
        isGroup = isGroup,
        conversationId = conversationId,
        messageId = messageId,
        participantUserIds = normalizedRecipients,
        nowMs = nowMs,
    )
}

/**
 * 在调用方已打开的数据库事务内写入 `kind = CONVERSATION` 同步事件。
 *
 * - 群聊/频道共享变更（`isGroup == true`）：仅写 1 条 `user_id = "*"` 哨兵事件（方案 (a)，O(1) 扇出），
 *   所有当前成员在拉取时通过 `chat_participants` 且 `created_at >= joined_at` 过滤可见。
 *   语义说明：新加入成员的入群事务对 `chat_participants.joined_at` 与本次 `CONVERSATION` 事件的
 *   `created_at` 共用同一时间戳 `now`，因此新成员可见本次加入事件、不可见入群前的群事件；
 *   被移出或主动退群的用户不再属于 `chat_participants`，拉取时不可见该哨兵事件（与 [UserEventKind.GROUP_MESSAGE] 一致）。
 * - 私聊共享策略或个人偏好变更（`isGroup == false`）：按去重 [targetUserIds] 各写 1 条专属事件
 *   （例如个人置顶/归档/免打扰仅写操作者 1 行，1:1 阅后即焚写双方最多 2 行）。
 */
fun recordConversationSyncEventInTx(
    isGroup: Boolean,
    conversationId: String,
    payloadRef: String,
    targetUserIds: Collection<String> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
): Long? {
    if (isGroup) {
        return insertUserEventInTx(
            userId = GROUP_EVENT_SCOPE_USER_ID,
            kind = UserEventKind.CONVERSATION,
            conversationId = conversationId,
            payloadRef = payloadRef,
            nowMs = nowMs,
        )
    }
    var lastPts: Long? = null
    targetUserIds
        .asSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .forEach { targetId ->
            lastPts = insertUserEventInTx(
                userId = targetId,
                kind = UserEventKind.CONVERSATION,
                conversationId = conversationId,
                payloadRef = payloadRef,
                nowMs = nowMs,
            )
        }
    return lastPts
}

/**
 * 在调用方已打开的数据库事务内按「状态翻转 + 最短间隔节流」写入 `kind = PRESENCE` 事件。
 *
 * 策略说明（依托既有 `Users.isOnline` / `Users.lastSeen` 语义）：
 * - WebSocket 连接/断开与入站 `PRESENCE` 控制帧（上限 60/min/user）都会调用 `UserRepository.setOnline`；
 * - 若 `previousOnline == newOnline`（如多端重复上线或同态前后台心跳），跳过写入；
 * - 若状态发生翻转，查询 `user_events` 中该用户最近一条 `PRESENCE` 事件的 `created_at`
 *   （复用 `idx_user_events_user_id_id` 索引），间隔不足 [minIntervalMs]（默认 30s）时跳过写入；
 * - 使用数据库内时间戳作为权威节流源：与 `Users.update` 同事务原子提交、无进程内状态泄漏、多实例一致；
 * - 实时 WS `broadcastUserStatus` 仍走独立低延迟路径，不受本节流影响。
 *
 * @return 实际写入时返回分配的 `pts`，被抑制时返回 `null`。
 */
fun recordPresenceSyncEventInTx(
    userId: String,
    previousOnline: Boolean,
    newOnline: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    minIntervalMs: Long = PRESENCE_EVENT_MIN_INTERVAL_MS,
): Long? {
    if (userId.isBlank() || previousOnline == newOnline) return null
    val lastCreatedAt = UserEvents
        .select(UserEvents.createdAt)
        .where {
            (UserEvents.userId eq userId) and (UserEvents.kind eq UserEventKind.PRESENCE)
        }
        .orderBy(UserEvents.id to SortOrder.DESC)
        .limit(1)
        .firstOrNull()
        ?.get(UserEvents.createdAt)
    if (lastCreatedAt != null && nowMs - lastCreatedAt < minIntervalMs) {
        return null
    }
    return insertUserEventInTx(
        userId = userId,
        kind = UserEventKind.PRESENCE,
        conversationId = null,
        payloadRef = UserEventPayloadRef.PRESENCE,
        nowMs = nowMs,
    )
}

internal fun insertUserEventInTx(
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

        val visibilityPredicate = visibilityPredicate(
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
            else -> currentPtsInTx(userId)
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
        currentPtsInTx(userId)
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

    private fun currentPtsInTx(userId: String): Long {
        val maxIdExpr = UserEvents.id.max()
        val predicate = visibilityPredicate(
            userId = userId,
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
        conversationFilter: String?,
    ): Op<Boolean> {
        val directPredicate: Op<Boolean> = if (conversationFilter != null) {
            (UserEvents.userId eq userId) and (UserEvents.conversationId eq conversationFilter)
        } else {
            UserEvents.userId eq userId
        }
        val memberAtEventTime = exists(
            ChatParticipants
                .select(ChatParticipants.chatId)
                .where {
                    val base = (ChatParticipants.userId eq userId) and
                        (UserEvents.conversationId eq ChatParticipants.chatId) and
                        (UserEvents.createdAt greaterEq ChatParticipants.joinedAt)
                    if (conversationFilter != null) {
                        base and (ChatParticipants.chatId eq conversationFilter)
                    } else {
                        base
                    }
                },
        )
        val groupPredicate: Op<Boolean> = if (conversationFilter != null) {
            (UserEvents.userId eq GROUP_EVENT_SCOPE_USER_ID) and
                (UserEvents.kind inList GROUP_SCOPED_EVENT_KINDS) and
                (UserEvents.conversationId eq conversationFilter) and
                memberAtEventTime
        } else {
            (UserEvents.userId eq GROUP_EVENT_SCOPE_USER_ID) and
                (UserEvents.kind inList GROUP_SCOPED_EVENT_KINDS) and
                memberAtEventTime
        }
        return directPredicate or groupPredicate
    }

    companion object {
        const val DEFAULT_SYNC_LIMIT = 100
        const val MAX_SYNC_LIMIT = 500
        const val DEFAULT_PURGE_BATCH_SIZE = 1_000
        const val MAX_PURGE_BATCH_SIZE = 5_000
    }
}
