package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.StoriesFeedResponse
import com.maodouchat.server.service.SocialGraphService
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

internal suspend fun StoryRepository.listVisibleStoriesImpl(
    viewerId: String,
    nowMs: Long,
): StoriesFeedResponse = serverTransaction {
    val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
    val contactIds = SocialGraphService.contactIds(viewerId)
    val candidateRows = Stories.selectAll()
        .where { Stories.expiresAt greater nowMs }
        .orderBy(Stories.createdAt to SortOrder.DESC, Stories.id to SortOrder.ASC)
        .toList()
    if (candidateRows.isEmpty()) {
        return@serverTransaction StoriesFeedResponse(
            stories = emptyList(),
            viewedStoryIds = emptyList(),
            serverTimeMs = nowMs,
        )
    }

    val authorIds = candidateRows
        .map { it[Stories.authorId] }
        .filter { it == viewerId || it !in blockedIds }
        .distinct()
    if (authorIds.isEmpty()) {
        return@serverTransaction StoriesFeedResponse(
            stories = emptyList(),
            viewedStoryIds = emptyList(),
            serverTimeMs = nowMs,
        )
    }

    val activeAuthors = Users.select(Users.id, Users.name, Users.avatar)
        .where { (Users.id inList authorIds) and Users.deletedAt.isNull() }
        .associateBy { it[Users.id] }

    val closeFriendAuthors = candidateRows
        .asSequence()
        .filter { it[Stories.privacy] == StoryRepository.PRIVACY_CLOSE_FRIENDS && it[Stories.authorId] != viewerId }
        .map { it[Stories.authorId] }
        .filter { it in activeAuthors }
        .distinct()
        .toList()
    val authorsAllowingViewerAsCloseFriend = if (closeFriendAuthors.isEmpty()) {
        emptySet()
    } else {
        StoryCloseFriends.select(StoryCloseFriends.ownerId)
            .where {
                (StoryCloseFriends.ownerId inList closeFriendAuthors) and
                    (StoryCloseFriends.friendId eq viewerId)
            }
            .mapTo(hashSetOf()) { it[StoryCloseFriends.ownerId] }
    }

    val keptRows = ArrayList<ResultRow>()
    val perAuthorCount = HashMap<String, Int>()
    for (row in candidateRows) {
        val authorId = row[Stories.authorId]
        if (authorId !in activeAuthors) continue
        if (!canViewStory(
                authorId = authorId,
                privacy = row[Stories.privacy],
                viewerId = viewerId,
                blockedIds = blockedIds,
                contactIds = contactIds,
                closeFriendOwnerIds = authorsAllowingViewerAsCloseFriend,
            )
        ) {
            continue
        }
        val currentCount = perAuthorCount[authorId] ?: 0
        if (currentCount >= StoryRepository.MAX_STORIES_PER_AUTHOR) continue
        keptRows += row
        perAuthorCount[authorId] = currentCount + 1
        if (keptRows.size >= StoryRepository.MAX_TOTAL_FEED_STORIES) break
    }

    if (keptRows.isEmpty()) {
        return@serverTransaction StoriesFeedResponse(
            stories = emptyList(),
            viewedStoryIds = emptyList(),
            serverTimeMs = nowMs,
        )
    }

    val keptIds = keptRows.map { it[Stories.id] }
    val viewedIds = StoryViews.select(StoryViews.storyId)
        .where { (StoryViews.viewerId eq viewerId) and (StoryViews.storyId inList keptIds) }
        .mapTo(linkedSetOf()) { it[StoryViews.storyId] }

    val ownStoryIds = keptRows
        .filter { it[Stories.authorId] == viewerId }
        .map { it[Stories.id] }
    val (viewCountsByStoryId, reactionCountsByStoryId) = loadOwnStoryEngagementCountsInTx(
        ownerId = viewerId,
        ownStoryIds = ownStoryIds,
        blockedIds = blockedIds,
    )
    val otherStoryIds = keptRows
        .filter { it[Stories.authorId] != viewerId }
        .map { it[Stories.id] }
    val myReactionsByStoryId = if (otherStoryIds.isEmpty()) {
        emptyMap()
    } else {
        StoryReactions.select(StoryReactions.storyId, StoryReactions.emoji)
            .where { (StoryReactions.viewerId eq viewerId) and (StoryReactions.storyId inList otherStoryIds) }
            .mapNotNull { row ->
                val emoji = StoryRepository.normalizeReaction(row[StoryReactions.emoji]) ?: return@mapNotNull null
                row[StoryReactions.storyId] to emoji
            }
            .toMap()
    }

    val orderedStories = keptRows
        .sortedWith(compareBy<ResultRow> { it[Stories.createdAt] }.thenBy { it[Stories.id] })
        .map { row ->
            val storyId = row[Stories.id]
            val authorId = row[Stories.authorId]
            val authorRow = activeAuthors.getValue(authorId)
            val isMine = authorId == viewerId
            row.toStoryItemResponse(
                authorName = authorRow[Users.name].ifBlank { authorId },
                authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
                viewed = storyId in viewedIds,
                viewCount = if (isMine) viewCountsByStoryId[storyId] ?: 0 else null,
                reactionCount = if (isMine) reactionCountsByStoryId[storyId] ?: 0 else null,
                myReaction = if (isMine) null else myReactionsByStoryId[storyId],
            )
        }

    StoriesFeedResponse(
        stories = orderedStories,
        viewedStoryIds = viewedIds.sorted(),
        serverTimeMs = nowMs,
    )
}
