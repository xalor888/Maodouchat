package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.UserEvents
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.exists
import org.jetbrains.exposed.sql.max
import org.jetbrains.exposed.sql.or

/** 允许通过群哨兵 `user_id = "*"` 扇出并在读取端按 `chat_participants` 过滤的事件类型。 */
private val GROUP_SCOPED_EVENT_KINDS = listOf(
    UserEventKind.GROUP_MESSAGE,
    UserEventKind.CONVERSATION,
)

internal fun currentUserPtsInTx(userId: String): Long {
    val maxIdExpr = UserEvents.id.max()
    val predicate = userSyncVisibilityPredicate(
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

internal fun userSyncVisibilityPredicate(
    userId: String,
    conversationFilter: String?,
): Op<Boolean> {
    val directBase = UserEvents.userId eq userId
    val directPredicate: Op<Boolean> = if (conversationFilter != null) {
        directBase and (UserEvents.conversationId eq conversationFilter)
    } else {
        directBase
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
    val groupBase = (UserEvents.userId eq GROUP_EVENT_SCOPE_USER_ID) and
        (UserEvents.kind inList GROUP_SCOPED_EVENT_KINDS) and
        memberAtEventTime
    val groupPredicate: Op<Boolean> = if (conversationFilter != null) {
        groupBase and (UserEvents.conversationId eq conversationFilter)
    } else {
        groupBase
    }
    return directPredicate or groupPredicate
}

internal fun ResultRow.toUserSyncEvent(): UserSyncEvent = UserSyncEvent(
    pts = this[UserEvents.id],
    kind = this[UserEvents.kind],
    conversationId = this[UserEvents.conversationId],
    payloadRef = this[UserEvents.payloadRef],
    createdAt = this[UserEvents.createdAt],
)
