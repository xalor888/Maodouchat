package com.maodouchat.server.service

import com.maodouchat.server.db.BlockedUsers
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll

// 拉黑读操作：单查、双向查、批量查。
// 这些入口在消息 fanout、动态可见性、通话准入里每请求命中；SQL 不得跑在 Ktor handler
// 所在的事件循环线程上，统一 suspend + serverTransaction（显式绑定 Database）。
// 已在事务里的调用点改用 *InTx 变体，避免嵌套开事务。
suspend fun BlockService.getBlockedUsers(userId: String): List<String> = serverTransaction {
    BlockedUsers.selectAll().where { BlockedUsers.blockerId eq userId }.map { it[BlockedUsers.blockedId] }
}

suspend fun BlockService.hasBlocked(blockerId: String, blockedId: String): Boolean =
    serverTransaction {
        !BlockedUsers.selectAll()
            .where { (BlockedUsers.blockerId eq blockerId) and (BlockedUsers.blockedId eq blockedId) }
            .empty()
    }

suspend fun BlockService.isBlockedEitherWay(a: String, b: String): Boolean {
    if (a.isBlank() || b.isBlank() || a == b) return false
    // 双向一次查：之前两次 hasBlocked 分开查有竞态窗口，会返回过期结果。
    return serverTransaction { isBlockedEitherWayInTx(a, b) }
}

/** 已在事务内时复用（好友请求发起/受理已持锁）：不得再开事务。 */
internal fun BlockService.isBlockedEitherWayInTx(a: String, b: String): Boolean {
    if (a.isBlank() || b.isBlank() || a == b) return false
    return !BlockedUsers.selectAll()
        .where {
            ((BlockedUsers.blockerId eq a) and (BlockedUsers.blockedId eq b)) or
                ((BlockedUsers.blockerId eq b) and (BlockedUsers.blockedId eq a))
        }
        .empty()
}

// 批量双向拉黑查询：一次 SQL 返回 targetIds 中与 viewerId 任一方向拉黑的集合，供群消息 fanout / push 收件人过滤用。
suspend fun BlockService.blockedEitherWayIds(viewerId: String, targetIds: List<String>): Set<String> {
    if (viewerId.isBlank() || targetIds.isEmpty()) return emptySet()
    return serverTransaction { blockedEitherWayIdsInTx(viewerId, targetIds) }
}

/** 已在事务内时复用：一次 SQL 返回 targetIds 中与 viewerId 任一方向拉黑的集合。 */
internal fun BlockService.blockedEitherWayIdsInTx(viewerId: String, targetIds: List<String>): Set<String> {
    if (viewerId.isBlank() || targetIds.isEmpty()) return emptySet()
    val blockedByViewer = BlockedUsers.select(BlockedUsers.blockedId)
        .where { (BlockedUsers.blockerId eq viewerId) and (BlockedUsers.blockedId inList targetIds) }
        .map { it[BlockedUsers.blockedId] }
        .toSet()
    val blockedViewer = BlockedUsers.select(BlockedUsers.blockerId)
        .where { (BlockedUsers.blockedId eq viewerId) and (BlockedUsers.blockerId inList targetIds) }
        .map { it[BlockedUsers.blockerId] }
        .toSet()
    return blockedByViewer + blockedViewer
}

// 批量判断用户集合内是否存在任一方向拉黑，供建群/建频道入群前校验，避免 N+1。
suspend fun BlockService.hasBlockedPair(userIds: List<String>): Boolean {
    val distinct = userIds.distinct()
    if (distinct.size < 2) return false
    return serverTransaction { hasBlockedPairInTx(distinct) }
}

/** 已在事务内时复用。 */
internal fun BlockService.hasBlockedPairInTx(userIds: List<String>): Boolean {
    val distinct = userIds.distinct()
    if (distinct.size < 2) return false
    return !BlockedUsers.selectAll()
        .where {
            (BlockedUsers.blockerId inList distinct) and
                (BlockedUsers.blockedId inList distinct) and
                (BlockedUsers.blockerId neq BlockedUsers.blockedId)
        }
        .limit(1)
        .empty()
}
