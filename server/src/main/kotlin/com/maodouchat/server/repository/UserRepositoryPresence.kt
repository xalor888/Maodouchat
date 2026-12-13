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
 * 检查用户是否允许广播在线状态（showOnline 隐私设置）
 */
fun UserRepository.shouldBroadcastOnline(userId: String): Boolean {
    return transaction {
        Users.selectAll().where { Users.id eq userId }
            .firstOrNull()?.let { row ->
                UserRepository.onlineVisibleToAnyone(row[Users.showOnline], row[Users.onlineVisibility])
            } ?: false
    }
}


suspend fun UserRepository.shouldShowOnlineTo(targetId: String, viewerId: String?): Boolean {
    if (viewerId.isNullOrBlank()) return false
    if (targetId == viewerId) return true
    return serverTransaction {
        val row = Users.selectAll().where { Users.id eq targetId }.firstOrNull() ?: return@serverTransaction false
        UserRepository.onlineVisibleToViewer(
            showOnline = row[Users.showOnline],
            visibility = row[Users.onlineVisibility],
            targetId = targetId,
            viewerId = viewerId
        )
    }
}

/**
 * [shouldShowOnlineTo] 的批量版：一次查出 target 的可见性设置（contacts 时再一条好友关系查询），
 * 供在线状态广播过滤。此前广播循环对每个在线用户各查 1~2 次（PRESENCE_FANOUT_CAP=500 →
 * 最多约 1000 条 SQL），是这条高频路径上的 N+1。
 *
 * 返回值不含 [targetId] 自己（广播循环本来就排除自己）。可见性判定复用同一个
 * [UserRepository.normalizeOnlineVisibility] 与好友关系表，语义与单条版一致。
 */
suspend fun UserRepository.onlineVisibleViewerIds(targetId: String, viewerIds: Collection<String>): Set<String> {
    val ids = viewerIds.asSequence().filter { it.isNotBlank() && it != targetId }.distinct().toList()
    if (ids.isEmpty()) return emptySet()
    return serverTransaction {
        val row = Users.selectAll().where { Users.id eq targetId }.firstOrNull()
            ?: return@serverTransaction emptySet()
        if (!row[Users.showOnline]) return@serverTransaction emptySet()
        when (UserRepository.normalizeOnlineVisibility(row[Users.onlineVisibility], row[Users.showOnline])) {
            "everyone" -> ids.toSet()
            "contacts" -> Friendships.selectAll().where {
                ((Friendships.userLowId eq targetId) and (Friendships.userHighId inList ids)) or
                    ((Friendships.userHighId eq targetId) and (Friendships.userLowId inList ids))
            }.mapTo(hashSetOf()) { friend ->
                if (friend[Friendships.userLowId] == targetId) friend[Friendships.userHighId]
                else friend[Friendships.userLowId]
            }
            else -> emptySet()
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
