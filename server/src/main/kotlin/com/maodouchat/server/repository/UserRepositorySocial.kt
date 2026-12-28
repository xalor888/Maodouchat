package com.maodouchat.server.repository

// 资料/用户名/拉黑社交簇：原 UserRepository 成员按域拆出的顶层扩展函数（同包调用，零行为改动）。
import com.maodouchat.server.db.*
import com.maodouchat.server.model.UserResponse
import com.maodouchat.server.service.blockUser
import com.maodouchat.server.service.blockedEitherWayIds
import com.maodouchat.server.service.getBlockedUsers
import com.maodouchat.server.service.hasBlocked
import com.maodouchat.server.service.hasBlockedPair
import com.maodouchat.server.service.isBlockedEitherWay
import com.maodouchat.server.service.isBlockedEitherWayInTx
import com.maodouchat.server.service.toPublicUser
import com.maodouchat.server.service.unblockUser
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.selectAll

suspend fun UserRepository.updateProfile(userId: String, name: String? = null, status: String? = null) =
    profileService.updateProfile(userId, name, status)

suspend fun UserRepository.replaceAvatar(userId: String, avatarUrl: String?): AvatarReplacementResult? =
    profileService.replaceAvatar(userId, avatarUrl)

suspend fun UserRepository.isCurrentAvatarUrl(avatarUrl: String): Boolean =
    profileService.isCurrentAvatarUrl(avatarUrl)

suspend fun UserRepository.findByUsername(username: String): UserResponse? =
    profileService.findByUsername(username)

suspend fun UserRepository.findIdsByUsernames(usernames: Collection<String>): Map<String, String> =
    profileService.findIdsByUsernames(usernames)

suspend fun UserRepository.setUsername(userId: String, username: String): String? =
    profileService.setUsername(userId, username)

suspend fun UserRepository.clearUsername(userId: String): Boolean =
    profileService.clearUsername(userId)

suspend fun UserRepository.blockUser(blockerId: String, blockedId: String): Boolean = blockService.blockUser(blockerId, blockedId)

suspend fun UserRepository.unblockUser(blockerId: String, blockedId: String) = blockService.unblockUser(blockerId, blockedId)

suspend fun UserRepository.getBlockedUsers(userId: String): List<String> = blockService.getBlockedUsers(userId)

suspend fun UserRepository.hasBlocked(blockerId: String, blockedId: String): Boolean = blockService.hasBlocked(blockerId, blockedId)

suspend fun UserRepository.isBlockedEitherWay(a: String, b: String): Boolean = blockService.isBlockedEitherWay(a, b)

/** 已在事务内时复用（好友请求发起/受理等已持锁路径）。 */
internal fun UserRepository.isBlockedEitherWayInTx(a: String, b: String): Boolean = blockService.isBlockedEitherWayInTx(a, b)

suspend fun UserRepository.blockedEitherWayIds(viewerId: String, targetIds: List<String>): Set<String> =
    blockService.blockedEitherWayIds(viewerId, targetIds)

suspend fun UserRepository.hasBlockedPair(userIds: List<String>): Boolean = blockService.hasBlockedPair(userIds)

suspend fun UserRepository.getBlockedUserDetails(userId: String): List<UserResponse> {
    return serverTransaction {
        val blockedIds = BlockedUsers.selectAll()
            .where { BlockedUsers.blockerId eq userId }
            .map { it[BlockedUsers.blockedId] }
        if (blockedIds.isEmpty()) {
            emptyList()
        } else {
            Users.selectAll()
                .where { Users.id inList blockedIds }
                .map { it.toPublicUser() }
                .sortedBy { blockedIds.indexOf(it.id) }
        }
    }
}

fun UserRepository.isUniqueViolation(error: Throwable): Boolean =
    com.maodouchat.server.service.isUniqueViolation(error)
