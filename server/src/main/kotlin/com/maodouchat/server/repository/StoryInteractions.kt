package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.StoryReactionSummaryResponse
import com.maodouchat.server.model.StoryViewerResponse
import com.maodouchat.server.model.StoryViewersResponse
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.isUniqueViolation
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal suspend fun StoryRepository.markViewedImpl(
    storyId: String,
    viewerId: String,
    nowMs: Long,
): StoryViewResult = try {
    serverTransaction {
        val authorId = validateViewableStoryInTx(storyId, viewerId, nowMs)
            ?: return@serverTransaction StoryViewResult.Failed(StoryError.NotFound)
        val alreadyViewed = StoryViews.select(StoryViews.viewerId)
            .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId eq viewerId) }
            .limit(1)
            .any()
        if (!alreadyViewed) {
            StoryViews.insert {
                it[StoryViews.storyId] = storyId
                it[StoryViews.viewerId] = viewerId
                it[StoryViews.viewedAt] = nowMs
            }
        }
        StoryViewResult.Viewed(
            storyId = storyId,
            authorId = authorId,
            newlyViewed = !alreadyViewed,
        )
    }
} catch (conflict: ExposedSQLException) {
    if (!isUniqueViolation(conflict)) throw conflict
    serverTransaction {
        val authorId = validateViewableStoryInTx(storyId, viewerId, nowMs)
            ?: return@serverTransaction StoryViewResult.Failed(StoryError.NotFound)
        StoryViewResult.Viewed(
            storyId = storyId,
            authorId = authorId,
            newlyViewed = false,
        )
    }
}

internal suspend fun StoryRepository.listStoryViewersImpl(
    storyId: String,
    actorId: String,
    limit: Int,
    nowMs: Long,
): StoryViewersResult = serverTransaction {
    val safeLimit = limit.coerceIn(1, StoryRepository.MAX_VIEWERS_LIST_LIMIT)
    val storyRow = Stories.select(Stories.id, Stories.authorId)
        .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
        .firstOrNull()
        ?: return@serverTransaction StoryViewersResult.Failed(StoryError.NotFound)
    val authorId = storyRow[Stories.authorId]
    val authorActive = Users.select(Users.id)
        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
        .limit(1)
        .any()
    if (!authorActive) return@serverTransaction StoryViewersResult.Failed(StoryError.NotFound)
    if (authorId != actorId) return@serverTransaction StoryViewersResult.Failed(StoryError.Forbidden)

    val blockedIds = SocialGraphService.blockedEitherWayUserIds(actorId)
    val viewTimesByUserId = StoryViews.select(StoryViews.viewerId, StoryViews.viewedAt)
        .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId neq actorId) }
        .mapNotNull { row ->
            val viewerId = row[StoryViews.viewerId]
            if (viewerId in blockedIds) return@mapNotNull null
            viewerId to row[StoryViews.viewedAt]
        }
        .toMap()
    val reactionsByUserId = StoryReactions.select(
        StoryReactions.viewerId,
        StoryReactions.emoji,
        StoryReactions.reactedAt,
    )
        .where { (StoryReactions.storyId eq storyId) and (StoryReactions.viewerId neq actorId) }
        .mapNotNull { row ->
            val viewerId = row[StoryReactions.viewerId]
            if (viewerId in blockedIds) return@mapNotNull null
            val emoji = StoryRepository.normalizeReaction(row[StoryReactions.emoji]) ?: return@mapNotNull null
            viewerId to (emoji to row[StoryReactions.reactedAt])
        }
        .toMap()

    val candidateIds = (viewTimesByUserId.keys + reactionsByUserId.keys).distinct()
    if (candidateIds.isEmpty()) {
        return@serverTransaction StoryViewersResult.Loaded(
            StoryViewersResponse(
                storyId = storyId,
                viewCount = 0,
                reactionCount = 0,
            ),
        )
    }
    val activeUsersById = Users.select(Users.id, Users.name, Users.avatar)
        .where { (Users.id inList candidateIds) and Users.deletedAt.isNull() }
        .associateBy { it[Users.id] }
    if (activeUsersById.isEmpty()) {
        return@serverTransaction StoryViewersResult.Loaded(
            StoryViewersResponse(
                storyId = storyId,
                viewCount = 0,
                reactionCount = 0,
            ),
        )
    }

    val entries = activeUsersById.map { (userId, userRow) ->
        val reactionEntry = reactionsByUserId[userId]
        val viewedAtMs = viewTimesByUserId[userId] ?: reactionEntry?.second ?: 0L
        StoryViewerResponse(
            userId = userId,
            name = userRow[Users.name].ifBlank { userId },
            avatar = userRow[Users.avatar]?.takeIf { it.isNotBlank() },
            viewedAtMs = viewedAtMs,
            reaction = reactionEntry?.first,
            reactedAtMs = reactionEntry?.second,
        )
    }.sortedWith(
        compareByDescending<StoryViewerResponse> { maxOf(it.viewedAtMs, it.reactedAtMs ?: 0L) }
            .thenBy { it.userId },
    )
    val reactionSummaryMap = LinkedHashMap<String, Int>()
    for (viewer in entries) {
        val emoji = viewer.reaction ?: continue
        reactionSummaryMap[emoji] = (reactionSummaryMap[emoji] ?: 0) + 1
    }
    val reactionCounts = reactionSummaryMap.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenBy { StoryRepository.ALLOWED_REACTION_ORDER[it.key] ?: Int.MAX_VALUE },
        )
        .map { (emoji, count) -> StoryReactionSummaryResponse(emoji = emoji, count = count) }

    StoryViewersResult.Loaded(
        StoryViewersResponse(
            storyId = storyId,
            viewCount = entries.size,
            reactionCount = reactionSummaryMap.values.sum(),
            reactionCounts = reactionCounts,
            viewers = entries.take(safeLimit),
            hasMore = entries.size > safeLimit,
        ),
    )
}

internal suspend fun StoryRepository.setReactionImpl(
    storyId: String,
    actorId: String,
    emoji: String,
    nowMs: Long,
): StoryReactionResult {
    val normalizedEmoji = StoryRepository.normalizeReaction(emoji)
        ?: return StoryReactionResult.Failed(StoryError.InvalidReaction)
    return try {
        setReactionOnce(storyId, actorId, normalizedEmoji, nowMs)
    } catch (conflict: ExposedSQLException) {
        if (!isUniqueViolation(conflict)) throw conflict
        setReactionOnce(storyId, actorId, normalizedEmoji, nowMs)
    }
}

private suspend fun setReactionOnce(
    storyId: String,
    actorId: String,
    normalizedEmoji: String,
    nowMs: Long,
): StoryReactionResult = serverTransaction {
    val row = Stories.selectAll()
        .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
        .forUpdate()
        .firstOrNull()
        ?: return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    val authorId = row[Stories.authorId]
    val authorActive = Users.select(Users.id)
        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
        .limit(1)
        .any()
    if (!authorActive) return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    if (authorId == actorId) return@serverTransaction StoryReactionResult.Failed(StoryError.Forbidden)
    if (!isViewerAllowedForStoryRowInTx(row, actorId)) {
        return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    }

    val hasView = StoryViews.select(StoryViews.viewerId)
        .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId eq actorId) }
        .limit(1)
        .any()
    if (!hasView) {
        StoryViews.insert {
            it[StoryViews.storyId] = storyId
            it[StoryViews.viewerId] = actorId
            it[StoryViews.viewedAt] = nowMs
        }
    }

    val existingReaction = StoryReactions.select(StoryReactions.emoji)
        .where { (StoryReactions.storyId eq storyId) and (StoryReactions.viewerId eq actorId) }
        .firstOrNull()
    val reactionChanged = when {
        existingReaction == null -> {
            StoryReactions.insert {
                it[StoryReactions.storyId] = storyId
                it[StoryReactions.viewerId] = actorId
                it[StoryReactions.emoji] = normalizedEmoji
                it[StoryReactions.reactedAt] = nowMs
            }
            true
        }
        existingReaction[StoryReactions.emoji] != normalizedEmoji -> {
            StoryReactions.update({
                (StoryReactions.storyId eq storyId) and (StoryReactions.viewerId eq actorId)
            }) {
                it[StoryReactions.emoji] = normalizedEmoji
                it[StoryReactions.reactedAt] = nowMs
            }
            true
        }
        else -> false
    }
    StoryReactionResult.Updated(
        storyId = storyId,
        authorId = authorId,
        myReaction = normalizedEmoji,
        changed = reactionChanged || !hasView,
    )
}

internal suspend fun StoryRepository.removeReactionImpl(
    storyId: String,
    actorId: String,
    nowMs: Long,
): StoryReactionResult = serverTransaction {
    val row = Stories.selectAll()
        .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
        .forUpdate()
        .firstOrNull()
        ?: return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    val authorId = row[Stories.authorId]
    val authorActive = Users.select(Users.id)
        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
        .limit(1)
        .any()
    if (!authorActive) return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    if (authorId == actorId) return@serverTransaction StoryReactionResult.Failed(StoryError.Forbidden)
    if (!isViewerAllowedForStoryRowInTx(row, actorId)) {
        return@serverTransaction StoryReactionResult.Failed(StoryError.NotFound)
    }
    val deleted = StoryReactions.deleteWhere {
        (StoryReactions.storyId eq storyId) and (StoryReactions.viewerId eq actorId)
    }
    StoryReactionResult.Updated(
        storyId = storyId,
        authorId = authorId,
        myReaction = null,
        changed = deleted > 0,
    )
}
