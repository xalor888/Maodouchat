package com.maodouchat.server.service

import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.repository.StoryBroadcastAudience
import com.maodouchat.server.repository.StoryRepository
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll

internal suspend fun storyEventRecipientIds(
    audiences: List<StoryBroadcastAudience>,
    onlineUserIds: Collection<String>,
): Set<String> {
    val online = onlineUserIds.asSequence().filter { it.isNotBlank() }.distinct().toList()
    if (online.isEmpty() || audiences.isEmpty()) return emptySet()
    return serverTransaction {
        val recipients = linkedSetOf<String>()
        val blockedByAuthor = HashMap<String, Set<String>>()
        val contactsByAuthor = HashMap<String, Set<String>>()
        val closeFriendsByAuthor = HashMap<String, Set<String>>()

        for (audience in audiences) {
            val authorId = audience.authorId
            if (authorId in online) recipients += authorId
            when (audience.privacy) {
                StoryRepository.PRIVACY_ONLY_ME -> Unit
                StoryRepository.PRIVACY_EVERYONE -> {
                    val blocked = blockedByAuthor.getOrPut(authorId) {
                        BlockService().blockedEitherWayIdsInTx(authorId, online)
                    }
                    online.filterTo(recipients) { it == authorId || it !in blocked }
                }
                StoryRepository.PRIVACY_CONTACTS -> {
                    val blocked = blockedByAuthor.getOrPut(authorId) {
                        BlockService().blockedEitherWayIdsInTx(authorId, online)
                    }
                    val contacts = contactsByAuthor.getOrPut(authorId) {
                        SocialGraphService.contactIds(authorId)
                    }
                    online.filterTo(recipients) { it == authorId || (it in contacts && it !in blocked) }
                }
                StoryRepository.PRIVACY_CLOSE_FRIENDS -> {
                    val blocked = blockedByAuthor.getOrPut(authorId) {
                        BlockService().blockedEitherWayIdsInTx(authorId, online)
                    }
                    val closeFriends = audience.closeFriendIdsOverride ?: closeFriendsByAuthor.getOrPut(authorId) {
                        StoryCloseFriends.selectAll()
                            .where { StoryCloseFriends.ownerId eq authorId }
                            .mapTo(hashSetOf()) { it[StoryCloseFriends.friendId] }
                    }
                    online.filterTo(recipients) { it == authorId || (it in closeFriends && it !in blocked) }
                }
            }
        }
        recipients
    }
}
