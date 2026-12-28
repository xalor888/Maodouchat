package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.StoryItemResponse
import com.maodouchat.server.service.SocialGraphService
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

internal fun ResultRow.toStoryItemResponse(
    authorName: String,
    authorAvatar: String?,
    viewed: Boolean,
    viewCount: Int?,
    reactionCount: Int?,
    myReaction: String?,
    privacyOverride: String? = null,
): StoryItemResponse {
    val rawMediaUrl = this[Stories.mediaUrl]?.takeIf { it.isNotBlank() }
    val rawMediaType = this[Stories.mediaType]?.trim()?.uppercase()
    val isVoice = rawMediaUrl != null && rawMediaType == StoryRepository.MEDIA_TYPE_VOICE
    val isVideo = rawMediaUrl != null && rawMediaType == StoryRepository.MEDIA_TYPE_VIDEO
    val imageUrl = if (!isVoice && !isVideo) rawMediaUrl else null
    val voiceUrl = if (isVoice) rawMediaUrl else null
    val videoUrl = if (isVideo) rawMediaUrl else null
    val width = this[Stories.mediaWidth]
    val height = this[Stories.mediaHeight]
    val validDims = (imageUrl != null || videoUrl != null) &&
        width != null &&
        height != null &&
        width > 0 &&
        height > 0
    val durationMs = when {
        isVoice -> this[Stories.mediaDurationMs]?.takeIf { it in 1L..StoryRepository.MAX_VOICE_DURATION_MS }
        isVideo -> this[Stories.mediaDurationMs]?.takeIf { it in 1L..StoryRepository.MAX_VIDEO_DURATION_MS }
        else -> null
    }
    return StoryItemResponse(
        id = this[Stories.id],
        authorId = this[Stories.authorId],
        authorName = authorName,
        authorAvatar = authorAvatar,
        text = this[Stories.text],
        caption = this[Stories.caption],
        backgroundPresetId = StoryRepository.normalizeBackgroundPreset(this[Stories.backgroundPresetId]),
        privacy = privacyOverride ?: this[Stories.privacy],
        createdAtMs = this[Stories.createdAt],
        expiresAtMs = this[Stories.expiresAt],
        viewed = viewed,
        viewCount = viewCount,
        reactionCount = reactionCount,
        myReaction = myReaction,
        mediaType = when {
            isVideo -> StoryRepository.MEDIA_TYPE_VIDEO
            isVoice -> StoryRepository.MEDIA_TYPE_VOICE
            imageUrl != null -> StoryRepository.MEDIA_TYPE_IMAGE
            else -> null
        },
        imageUrl = imageUrl,
        mediaWidth = if (validDims) width else null,
        mediaHeight = if (validDims) height else null,
        voiceUrl = voiceUrl,
        videoUrl = videoUrl,
        mediaDurationMs = durationMs,
    )
}

internal fun loadOwnStoryEngagementCountsInTx(
    ownerId: String,
    ownStoryIds: List<String>,
    blockedIds: Set<String>,
): Pair<Map<String, Int>, Map<String, Int>> {
    if (ownStoryIds.isEmpty()) return emptyMap<String, Int>() to emptyMap()
    val viewPairs = StoryViews.select(StoryViews.storyId, StoryViews.viewerId)
        .where { (StoryViews.storyId inList ownStoryIds) and (StoryViews.viewerId neq ownerId) }
        .mapNotNull { row ->
            val viewerId = row[StoryViews.viewerId]
            if (viewerId in blockedIds) return@mapNotNull null
            row[StoryViews.storyId] to viewerId
        }
    val reactionPairs = StoryReactions.select(
        StoryReactions.storyId,
        StoryReactions.viewerId,
        StoryReactions.emoji,
    )
        .where { (StoryReactions.storyId inList ownStoryIds) and (StoryReactions.viewerId neq ownerId) }
        .mapNotNull { row ->
            val viewerId = row[StoryReactions.viewerId]
            if (viewerId in blockedIds) return@mapNotNull null
            if (StoryRepository.normalizeReaction(row[StoryReactions.emoji]) == null) return@mapNotNull null
            row[StoryReactions.storyId] to viewerId
        }
    val candidateIds = (viewPairs.map { it.second } + reactionPairs.map { it.second }).distinct()
    if (candidateIds.isEmpty()) return emptyMap<String, Int>() to emptyMap()
    val activeViewerIds = Users.select(Users.id)
        .where { (Users.id inList candidateIds) and Users.deletedAt.isNull() }
        .mapTo(hashSetOf()) { it[Users.id] }
    if (activeViewerIds.isEmpty()) return emptyMap<String, Int>() to emptyMap()

    val viewersByStoryId = HashMap<String, HashSet<String>>()
    for ((storyId, viewerId) in viewPairs) {
        if (viewerId !in activeViewerIds) continue
        viewersByStoryId.getOrPut(storyId) { hashSetOf() } += viewerId
    }
    val reactorsByStoryId = HashMap<String, HashSet<String>>()
    for ((storyId, viewerId) in reactionPairs) {
        if (viewerId !in activeViewerIds) continue
        reactorsByStoryId.getOrPut(storyId) { hashSetOf() } += viewerId
        viewersByStoryId.getOrPut(storyId) { hashSetOf() } += viewerId
    }
    val viewCounts = viewersByStoryId.mapValues { it.value.size }
    val reactionCounts = reactorsByStoryId.mapValues { it.value.size }
    return viewCounts to reactionCounts
}

internal fun validateViewableStoryInTx(
    storyId: String,
    viewerId: String,
    nowMs: Long,
): String? {
    val row = Stories.selectAll()
        .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
        .firstOrNull()
        ?: return null
    val authorId = row[Stories.authorId]
    val authorActive = Users.select(Users.id)
        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
        .limit(1)
        .any()
    if (!authorActive) return null
    if (authorId == viewerId) return authorId
    return if (isViewerAllowedForStoryRowInTx(row, viewerId)) authorId else null
}

internal fun isViewerAllowedForStoryRowInTx(
    row: ResultRow,
    viewerId: String,
): Boolean {
    val authorId = row[Stories.authorId]
    val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
    if (authorId in blockedIds) return false
    val privacy = row[Stories.privacy]
    return when (privacy) {
        StoryRepository.PRIVACY_EVERYONE -> true
        StoryRepository.PRIVACY_CONTACTS -> authorId in SocialGraphService.contactIds(viewerId)
        StoryRepository.PRIVACY_CLOSE_FRIENDS -> StoryCloseFriends.select(StoryCloseFriends.friendId)
            .where { (StoryCloseFriends.ownerId eq authorId) and (StoryCloseFriends.friendId eq viewerId) }
            .limit(1)
            .any()
        StoryRepository.PRIVACY_ONLY_ME -> false
        else -> false
    }
}

internal fun loadCloseFriendIdsInTx(ownerId: String): Set<String> =
    StoryCloseFriends.select(StoryCloseFriends.friendId)
        .where { StoryCloseFriends.ownerId eq ownerId }
        .mapTo(hashSetOf()) { it[StoryCloseFriends.friendId] }

internal fun canViewStory(
    authorId: String,
    privacy: String,
    viewerId: String,
    blockedIds: Set<String>,
    contactIds: Set<String>,
    closeFriendOwnerIds: Set<String>,
): Boolean {
    if (authorId == viewerId) return true
    if (authorId in blockedIds) return false
    return when (privacy) {
        StoryRepository.PRIVACY_EVERYONE -> true
        StoryRepository.PRIVACY_CONTACTS -> authorId in contactIds
        StoryRepository.PRIVACY_CLOSE_FRIENDS -> authorId in closeFriendOwnerIds
        StoryRepository.PRIVACY_ONLY_ME -> false
        else -> false
    }
}
