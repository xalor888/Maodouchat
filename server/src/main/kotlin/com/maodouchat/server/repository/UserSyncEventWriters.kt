package com.maodouchat.server.repository

import com.maodouchat.server.db.UserEvents
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.insert

internal fun normalizeDistinctUserIds(userIds: Collection<String>): List<String> =
    userIds
        .asSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .toList()

/**
 * 在调用方已打开的数据库事务内写入 O(1) 扇出的消息同步事件：
 * - 群聊/频道（`isGroup == true`）：仅写 1 条 `user_id = "*"`、`kind = "GROUP_MESSAGE"` 的共享事件，
 *   所有当前成员在拉取时通过 `chat_participants` 过滤可见，避免大群 O(N) 写放大；
 * - 私聊（`isGroup == false`）：按去重参与者列表批量写入 `kind = "MESSAGE"` 事件。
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
    batchInsertUserEventsInTx(
        userIds = participantUserIds,
        kind = UserEventKind.MESSAGE,
        conversationId = conversationId,
        payloadRef = messageId,
        nowMs = nowMs,
    )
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
    val normalizedRecipients = normalizeDistinctUserIds(recipientUserIds)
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
    normalizeDistinctUserIds(targetUserIds).forEach { targetId ->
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

internal fun batchInsertUserEventsInTx(
    userIds: Collection<String>,
    kind: String,
    conversationId: String?,
    payloadRef: String?,
    nowMs: Long,
): Int {
    val normalized = normalizeDistinctUserIds(userIds)
    if (normalized.isEmpty()) return 0
    UserEvents.batchInsert(normalized, shouldReturnGeneratedValues = false) { targetUserId ->
        this[UserEvents.userId] = targetUserId
        this[UserEvents.kind] = kind
        this[UserEvents.conversationId] = conversationId
        this[UserEvents.payloadRef] = payloadRef
        this[UserEvents.createdAt] = nowMs
    }
    return normalized.size
}
