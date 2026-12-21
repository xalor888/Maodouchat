package com.maodouchat.server.repository

// 在线状态簇（广播/可见性/写在线）：原 UserRepository 成员按域拆出的顶层扩展函数（同包调用，零行为改动）。
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.Friendships
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

/**
 * 检查用户是否允许广播在线状态（showOnline 隐私设置；showOnline=true 且 nobody 但配置了 ALLOW 例外时也允许进入广播过滤）。
 */
fun UserRepository.shouldBroadcastOnline(userId: String): Boolean {
    return transaction {
        Users.selectAll().where { Users.id eq userId }
            .firstOrNull()?.let { row ->
                val showOnline = row[Users.showOnline]
                if (!showOnline) return@let false
                if (UserRepository.onlineVisibleToAnyone(showOnline, row[Users.onlineVisibility])) {
                    true
                } else {
                    hasAnyAllowPresenceExceptionInTx(userId)
                }
            } ?: false
    }
}


suspend fun UserRepository.shouldShowOnlineTo(targetId: String, viewerId: String?): Boolean {
    if (viewerId.isNullOrBlank()) return false
    if (targetId == viewerId) return true
    return serverTransaction {
        val row = Users.selectAll().where { Users.id eq targetId }.firstOrNull() ?: return@serverTransaction false
        val showOnline = row[Users.showOnline]
        if (!showOnline) return@serverTransaction false
        val exception = presenceExceptionKindInTx(targetId, viewerId)
        val normalized = UserRepository.normalizeOnlineVisibility(row[Users.onlineVisibility], showOnline)
        val isFriend = if (exception == PresenceExceptionKind.NONE && normalized == "contacts") {
            FriendRepository().areFriendsInTransaction(targetId, viewerId)
        } else {
            false
        }
        UserRepository.resolvePresenceVisibility(
            showOnline = showOnline,
            visibility = normalized,
            isFriend = isFriend,
            exception = exception,
        )
    }
}

/**
 * [shouldShowOnlineTo] 的批量版：一次查出 target 的可见性设置与例外名单（contacts 时再一条好友关系查询），
 * 供在线状态广播过滤。此前广播循环对每个在线用户各查 1~2 次（PRESENCE_FANOUT_CAP=500 →
 * 最多约 1000 条 SQL），是这条高频路径上的 N+1。
 *
 * 返回值不含 [targetId] 自己（广播循环本来就排除自己）。可见性判定复用同一个
 * [UserRepository.resolvePresenceVisibility]，语义与单条版一致。
 */
suspend fun UserRepository.onlineVisibleViewerIds(targetId: String, viewerIds: Collection<String>): Set<String> {
    val ids = viewerIds.asSequence().filter { it.isNotBlank() && it != targetId }.distinct().toList()
    if (ids.isEmpty()) return emptySet()
    return serverTransaction {
        val row = Users.selectAll().where { Users.id eq targetId }.firstOrNull()
            ?: return@serverTransaction emptySet()
        val showOnline = row[Users.showOnline]
        if (!showOnline) return@serverTransaction emptySet()
        val normalized = UserRepository.normalizeOnlineVisibility(row[Users.onlineVisibility], showOnline)
        val exceptions = loadPresenceExceptionsInTx(targetId)
        val friends = if (normalized == "contacts") {
            Friendships.selectAll().where {
                ((Friendships.userLowId eq targetId) and (Friendships.userHighId inList ids)) or
                    ((Friendships.userHighId eq targetId) and (Friendships.userLowId inList ids))
            }.mapTo(hashSetOf()) { friend ->
                if (friend[Friendships.userLowId] == targetId) friend[Friendships.userHighId]
                else friend[Friendships.userLowId]
            }
        } else {
            emptySet()
        }
        ids.filterTo(hashSetOf()) { viewerId ->
            UserRepository.resolvePresenceVisibility(
                showOnline = showOnline,
                visibility = normalized,
                isFriend = viewerId in friends,
                exception = exceptions[viewerId] ?: PresenceExceptionKind.NONE,
            )
        }
    }
}


fun UserRepository.setOnline(userId: String, online: Boolean) {
    transaction {
        Users.update({ Users.id eq userId }) {
            it[isOnline] = online
            it[lastSeen] = System.currentTimeMillis()
        }
    }
}
