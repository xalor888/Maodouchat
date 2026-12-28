package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.deleteStoryMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.selectAll

internal suspend fun StoryRepository.getStoryAuthorIdImpl(storyId: String): String? {
    val normalizedId = storyId.trim()
    if (normalizedId.isEmpty()) return null
    return serverTransaction {
        Stories.select(Stories.authorId)
            .where { Stories.id eq normalizedId }
            .firstOrNull()
            ?.get(Stories.authorId)
    }
}

internal fun StoryRepository.deleteStoryForModerationInTxImpl(
    storyId: String,
    nowMs: Long,
): StoryModerationDeleteResult {
    val normalizedId = storyId.trim()
    if (normalizedId.isEmpty()) return StoryModerationDeleteResult.AlreadyGone
    val row = Stories.selectAll()
        .where { Stories.id eq normalizedId }
        .forUpdate()
        .firstOrNull()
        ?: return StoryModerationDeleteResult.AlreadyGone
    val authorId = row[Stories.authorId]
    val privacy = row[Stories.privacy]
    val mediaFilename = row[Stories.mediaFilename]
    val wasActive = row[Stories.expiresAt] > nowMs
    val closeFriends = if (privacy == StoryRepository.PRIVACY_CLOSE_FRIENDS) {
        loadCloseFriendIdsInTx(authorId)
    } else {
        null
    }
    StoryViews.deleteWhere { StoryViews.storyId eq normalizedId }
    StoryReactions.deleteWhere { StoryReactions.storyId eq normalizedId }
    Stories.deleteWhere { Stories.id eq normalizedId }
    return StoryModerationDeleteResult.Deleted(
        storyId = normalizedId,
        audience = StoryBroadcastAudience(
            authorId = authorId,
            privacy = privacy,
            closeFriendIdsOverride = closeFriends,
        ),
        mediaFilename = mediaFilename,
        wasActive = wasActive,
    )
}

internal suspend fun StoryRepository.cleanupDeletedStoryMediaImpl(filename: String): Boolean {
    if (filename.isBlank()) return false
    return StoryRepository.storyImageLock.withLock {
        withContext(Dispatchers.IO) {
            FileStorageService.deleteStoryMedia(filename)
        }
    }
}
