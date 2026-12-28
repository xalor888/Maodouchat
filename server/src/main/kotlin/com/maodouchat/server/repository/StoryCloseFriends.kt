package com.maodouchat.server.repository

import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.SocialGraphService
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.deleteWhere

internal suspend fun StoryRepository.getCloseFriendsImpl(ownerId: String): List<String> = serverTransaction {
    val storedIds = loadCloseFriendIdsInTx(ownerId)
    if (storedIds.isEmpty()) return@serverTransaction emptyList()
    val blockedIds = SocialGraphService.blockedEitherWayUserIds(ownerId)
    val activeIds = Users.select(Users.id)
        .where { (Users.id inList storedIds.toList()) and Users.deletedAt.isNull() }
        .mapTo(hashSetOf()) { it[Users.id] }
    storedIds
        .filter { it != ownerId && it in activeIds && it !in blockedIds }
        .sorted()
}

internal suspend fun StoryRepository.replaceCloseFriendsImpl(
    ownerId: String,
    friendIds: List<String>,
    nowMs: Long,
): StoryCloseFriendsReplaceResult {
    val requested = friendIds
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != ownerId }
        .distinct()
        .toList()
    if (requested.size > StoryRepository.MAX_CLOSE_FRIENDS) {
        return StoryCloseFriendsReplaceResult.Failed(StoryError.CloseFriendsTooMany)
    }
    return serverTransaction {
        val ownerExists = Users.select(Users.id)
            .where { (Users.id eq ownerId) and Users.deletedAt.isNull() }
            .forUpdate()
            .limit(1)
            .any()
        if (!ownerExists) {
            return@serverTransaction StoryCloseFriendsReplaceResult.Failed(StoryError.Forbidden)
        }
        val previousIds = loadCloseFriendIdsInTx(ownerId)
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(ownerId)
        val validIds = if (requested.isEmpty()) {
            emptyList()
        } else {
            val activeIds = Users.select(Users.id)
                .where { (Users.id inList requested) and Users.deletedAt.isNull() }
                .mapTo(hashSetOf()) { it[Users.id] }
            requested.filter { it in activeIds && it !in blockedIds }.sorted()
        }
        StoryCloseFriends.deleteWhere { StoryCloseFriends.ownerId eq ownerId }
        if (validIds.isNotEmpty()) {
            StoryCloseFriends.batchInsert(validIds) { friendId ->
                this[StoryCloseFriends.ownerId] = ownerId
                this[StoryCloseFriends.friendId] = friendId
                this[StoryCloseFriends.updatedAt] = nowMs
            }
        }
        val affected = LinkedHashSet<String>()
        affected += ownerId
        affected += previousIds
        affected += validIds
        StoryCloseFriendsReplaceResult.Updated(
            friendIds = validIds,
            affectedUserIds = affected,
        )
    }
}
