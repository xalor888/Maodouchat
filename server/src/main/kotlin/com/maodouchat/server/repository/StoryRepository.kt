package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryReactions
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.StoriesFeedResponse
import com.maodouchat.server.model.StoryItemResponse
import com.maodouchat.server.model.StoryReactionSummaryResponse
import com.maodouchat.server.model.StoryViewerResponse
import com.maodouchat.server.model.StoryViewersResponse
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.SavedStoryImage
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.decodeValidatedStoryImage
import com.maodouchat.server.service.deleteStoryImage
import com.maodouchat.server.service.isOwnedStoryImageFilename
import com.maodouchat.server.service.isStoryImageFilename
import com.maodouchat.server.service.isUniqueViolation
import com.maodouchat.server.service.listOwnedStoryImageFiles
import com.maodouchat.server.service.listStaleStoryImageFiles
import com.maodouchat.server.service.resolveFile
import com.maodouchat.server.service.resolveOwnedStoryImageMetadata
import com.maodouchat.server.service.saveDecodedStoryImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.exceptions.ExposedSQLException
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.batchInsert
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.util.UUID

data class StoryBroadcastAudience(
    val authorId: String,
    val privacy: String,
    val closeFriendIdsOverride: Set<String>? = null,
)

sealed interface StoryError {
    data object BlankText : StoryError
    data object TextTooLong : StoryError
    data object CaptionTooLong : StoryError
    data object InvalidExpiry : StoryError
    data object InvalidPrivacy : StoryError
    data object InvalidImage : StoryError
    data object ImageConflict : StoryError
    data object ImageQuotaExceeded : StoryError
    data object InvalidReaction : StoryError
    data object LimitReached : StoryError
    data object NotFound : StoryError
    data object Forbidden : StoryError
    data object CloseFriendsTooMany : StoryError
}

sealed interface StoryImageUploadResult {
    data class Uploaded(val image: SavedStoryImage) : StoryImageUploadResult
    data class Failed(val error: StoryError) : StoryImageUploadResult
}

sealed interface StoryImageAccessResult {
    data class Allowed(val storyId: String, val filename: String) : StoryImageAccessResult
    data object NotFound : StoryImageAccessResult
    data object Forbidden : StoryImageAccessResult
}

sealed interface StoryCreateResult {
    data class Created(
        val story: StoryItemResponse,
        val audience: StoryBroadcastAudience,
    ) : StoryCreateResult

    data class Failed(val error: StoryError) : StoryCreateResult
}

sealed interface StoryUpdatePrivacyResult {
    data class Updated(
        val story: StoryItemResponse,
        val previousAudience: StoryBroadcastAudience,
        val nextAudience: StoryBroadcastAudience,
    ) : StoryUpdatePrivacyResult

    data class Failed(val error: StoryError) : StoryUpdatePrivacyResult
}

sealed interface StoryDeleteResult {
    data class Deleted(
        val storyId: String,
        val audience: StoryBroadcastAudience,
    ) : StoryDeleteResult

    data class Failed(val error: StoryError) : StoryDeleteResult
}

sealed interface StoryViewResult {
    data class Viewed(
        val storyId: String,
        val authorId: String,
        val newlyViewed: Boolean,
    ) : StoryViewResult

    data class Failed(val error: StoryError) : StoryViewResult
}

sealed interface StoryViewersResult {
    data class Loaded(val response: StoryViewersResponse) : StoryViewersResult
    data class Failed(val error: StoryError) : StoryViewersResult
}

sealed interface StoryReactionResult {
    data class Updated(
        val storyId: String,
        val authorId: String,
        val myReaction: String?,
        val changed: Boolean,
    ) : StoryReactionResult

    data class Failed(val error: StoryError) : StoryReactionResult
}

sealed interface StoryCloseFriendsReplaceResult {
    data class Updated(
        val friendIds: List<String>,
        val affectedUserIds: Set<String>,
    ) : StoryCloseFriendsReplaceResult

    data class Failed(val error: StoryError) : StoryCloseFriendsReplaceResult
}

class StoryRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun listVisibleStories(
        viewerId: String,
        nowMs: Long = clock(),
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
            .filter { it[Stories.privacy] == PRIVACY_CLOSE_FRIENDS && it[Stories.authorId] != viewerId }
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
            if (currentCount >= MAX_STORIES_PER_AUTHOR) continue
            keptRows += row
            perAuthorCount[authorId] = currentCount + 1
            if (keptRows.size >= MAX_TOTAL_FEED_STORIES) break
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
                    val emoji = normalizeReaction(row[StoryReactions.emoji]) ?: return@mapNotNull null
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

    suspend fun uploadStoryImage(
        authorId: String,
        base64Data: String,
        nowMs: Long = clock(),
    ): StoryImageUploadResult {
        if (base64Data.isBlank()) return StoryImageUploadResult.Failed(StoryError.InvalidImage)
        val decoded = try {
            withContext(Dispatchers.IO) {
                FileStorageService.decodeValidatedStoryImage(base64Data)
            }
        } catch (error: IllegalArgumentException) {
            log.warn("Story image upload rejected for user {}: {}", authorId, error.message)
            return StoryImageUploadResult.Failed(StoryError.InvalidImage)
        }
        var consumed = false
        return try {
            storyImageLock.withLock {
                val quotaError = serverTransaction {
                    val authorActive = Users.select(Users.id)
                        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                        .forUpdate()
                        .limit(1)
                        .any()
                    if (!authorActive) return@serverTransaction StoryError.Forbidden
                    val activeCount = Stories.select(Stories.id)
                        .where { (Stories.authorId eq authorId) and (Stories.expiresAt greater nowMs) }
                        .count()
                    if (activeCount >= MAX_STORIES_PER_AUTHOR) {
                        return@serverTransaction StoryError.LimitReached
                    }
                    val claimedFilenames = Stories.select(Stories.mediaFilename)
                        .where { (Stories.authorId eq authorId) and Stories.mediaFilename.isNotNull() }
                        .mapNotNullTo(hashSetOf()) { it[Stories.mediaFilename] }
                    val unclaimedCount = FileStorageService.listOwnedStoryImageFiles(authorId)
                        .count { it !in claimedFilenames }
                    if (unclaimedCount >= MAX_UNCLAIMED_STORY_IMAGES_PER_USER) {
                        return@serverTransaction StoryError.ImageQuotaExceeded
                    }
                    null
                }
                if (quotaError != null) {
                    return@withLock StoryImageUploadResult.Failed(quotaError)
                }
                consumed = true
                val saved = withContext(Dispatchers.IO) {
                    FileStorageService.saveDecodedStoryImage(decoded, authorId)
                }
                StoryImageUploadResult.Uploaded(saved)
            }
        } finally {
            if (!consumed) decoded.flush()
        }
    }

    suspend fun deleteUnclaimedStoryImage(filename: String, userId: String): Boolean {
        if (!FileStorageService.isOwnedStoryImageFilename(filename, userId)) return false
        return storyImageLock.withLock {
            val canDelete = serverTransaction {
                val ownerActive = Users.select(Users.id)
                    .where { (Users.id eq userId) and Users.deletedAt.isNull() }
                    .forUpdate()
                    .limit(1)
                    .any()
                if (!ownerActive) return@serverTransaction false
                Stories.select(Stories.id)
                    .where { Stories.mediaFilename eq filename }
                    .limit(1)
                    .empty()
            }
            if (!canDelete) return@withLock false
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryImage(filename)
            }
        }
    }

    suspend fun resolveViewableImageStory(
        filename: String,
        viewerId: String,
        nowMs: Long = clock(),
    ): StoryImageAccessResult {
        if (!FileStorageService.isStoryImageFilename(filename)) return StoryImageAccessResult.NotFound
        return serverTransaction {
            val row = Stories.selectAll()
                .where { (Stories.mediaFilename eq filename) and (Stories.expiresAt greater nowMs) }
                .firstOrNull()
                ?: return@serverTransaction StoryImageAccessResult.NotFound
            val authorId = row[Stories.authorId]
            val authorActive = Users.select(Users.id)
                .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                .limit(1)
                .any()
            if (!authorActive) return@serverTransaction StoryImageAccessResult.NotFound
            val storyId = row[Stories.id]
            if (authorId == viewerId) {
                return@serverTransaction StoryImageAccessResult.Allowed(storyId, filename)
            }
            val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
            if (authorId in blockedIds) return@serverTransaction StoryImageAccessResult.Forbidden
            val privacy = row[Stories.privacy]
            val visible = when (privacy) {
                PRIVACY_EVERYONE -> true
                PRIVACY_CONTACTS -> authorId in SocialGraphService.contactIds(viewerId)
                PRIVACY_CLOSE_FRIENDS -> StoryCloseFriends.select(StoryCloseFriends.friendId)
                    .where { (StoryCloseFriends.ownerId eq authorId) and (StoryCloseFriends.friendId eq viewerId) }
                    .limit(1)
                    .any()
                PRIVACY_ONLY_ME -> false
                else -> false
            }
            if (visible) StoryImageAccessResult.Allowed(storyId, filename) else StoryImageAccessResult.Forbidden
        }
    }

    suspend fun createStory(
        authorId: String,
        text: String,
        caption: String = "",
        backgroundPresetId: String = DEFAULT_BACKGROUND_PRESET,
        privacy: String = PRIVACY_CONTACTS,
        ttlHours: Int = DEFAULT_TTL_HOURS,
        nowMs: Long = clock(),
        imageUrl: String? = null,
    ): StoryCreateResult {
        val cleanImageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedText = normalizeText(text)
        if (normalizedText.isEmpty() && cleanImageUrl == null) return StoryCreateResult.Failed(StoryError.BlankText)
        if (normalizedText.length > MAX_TEXT_LENGTH) return StoryCreateResult.Failed(StoryError.TextTooLong)
        val normalizedCaption = normalizeCaption(caption)
        if (normalizedCaption.length > MAX_CAPTION_LENGTH) return StoryCreateResult.Failed(StoryError.CaptionTooLong)
        if (ttlHours !in TTL_HOUR_PRESETS) return StoryCreateResult.Failed(StoryError.InvalidExpiry)
        val normalizedPrivacy = normalizePrivacy(privacy)
            ?: return StoryCreateResult.Failed(StoryError.InvalidPrivacy)
        val normalizedPreset = normalizeBackgroundPreset(backgroundPresetId)
        val imageMetadata = if (cleanImageUrl != null) {
            withContext(Dispatchers.IO) {
                FileStorageService.resolveOwnedStoryImageMetadata(cleanImageUrl, authorId)
            } ?: return StoryCreateResult.Failed(StoryError.InvalidImage)
        } else {
            null
        }

        val insertBlock: suspend () -> StoryCreateResult = {
            try {
                serverTransaction {
                    val authorRow = Users.select(Users.id, Users.name, Users.avatar)
                        .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                        .forUpdate()
                        .firstOrNull()
                        ?: return@serverTransaction StoryCreateResult.Failed(StoryError.Forbidden)

                    val activeCount = Stories.select(Stories.id)
                        .where { (Stories.authorId eq authorId) and (Stories.expiresAt greater nowMs) }
                        .count()
                    if (activeCount >= MAX_STORIES_PER_AUTHOR) {
                        return@serverTransaction StoryCreateResult.Failed(StoryError.LimitReached)
                    }
                    if (imageMetadata != null) {
                        if (FileStorageService.resolveFile("stories", imageMetadata.filename)?.isFile != true) {
                            return@serverTransaction StoryCreateResult.Failed(StoryError.InvalidImage)
                        }
                        val alreadyClaimed = Stories.select(Stories.id)
                            .where { Stories.mediaFilename eq imageMetadata.filename }
                            .limit(1)
                            .any()
                        if (alreadyClaimed) {
                            return@serverTransaction StoryCreateResult.Failed(StoryError.ImageConflict)
                        }
                    }

                    val storyId = idGenerator().trim().ifEmpty { UUID.randomUUID().toString() }
                    val expiresAtMs = nowMs + ttlHours * HOUR_MS
                    Stories.insert {
                        it[Stories.id] = storyId
                        it[Stories.authorId] = authorId
                        it[Stories.text] = normalizedText
                        it[Stories.caption] = normalizedCaption
                        it[Stories.backgroundPresetId] = normalizedPreset
                        it[Stories.privacy] = normalizedPrivacy
                        it[Stories.mediaType] = if (imageMetadata != null) MEDIA_TYPE_IMAGE else null
                        it[Stories.mediaUrl] = imageMetadata?.imageUrl
                        it[Stories.mediaFilename] = imageMetadata?.filename
                        it[Stories.mediaWidth] = imageMetadata?.width
                        it[Stories.mediaHeight] = imageMetadata?.height
                        it[Stories.createdAt] = nowMs
                        it[Stories.expiresAt] = expiresAtMs
                    }

                    val response = StoryItemResponse(
                        id = storyId,
                        authorId = authorId,
                        authorName = authorRow[Users.name].ifBlank { authorId },
                        authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
                        text = normalizedText,
                        caption = normalizedCaption,
                        backgroundPresetId = normalizedPreset,
                        privacy = normalizedPrivacy,
                        createdAtMs = nowMs,
                        expiresAtMs = expiresAtMs,
                        viewed = false,
                        viewCount = 0,
                        reactionCount = 0,
                        myReaction = null,
                        mediaType = if (imageMetadata != null) MEDIA_TYPE_IMAGE else null,
                        imageUrl = imageMetadata?.imageUrl,
                        mediaWidth = imageMetadata?.width,
                        mediaHeight = imageMetadata?.height,
                    )
                    StoryCreateResult.Created(
                        story = response,
                        audience = StoryBroadcastAudience(authorId = authorId, privacy = normalizedPrivacy),
                    )
                }
            } catch (conflict: ExposedSQLException) {
                if (imageMetadata != null && isUniqueViolation(conflict)) {
                    StoryCreateResult.Failed(StoryError.ImageConflict)
                } else {
                    throw conflict
                }
            }
        }

        return if (imageMetadata != null) {
            storyImageLock.withLock { insertBlock() }
        } else {
            insertBlock()
        }
    }

    suspend fun updatePrivacy(
        storyId: String,
        actorId: String,
        privacy: String,
        nowMs: Long = clock(),
    ): StoryUpdatePrivacyResult {
        val normalizedPrivacy = normalizePrivacy(privacy)
            ?: return StoryUpdatePrivacyResult.Failed(StoryError.InvalidPrivacy)
        return serverTransaction {
            val row = Stories.selectAll()
                .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.NotFound)
            val authorId = row[Stories.authorId]
            if (authorId != actorId) {
                return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.Forbidden)
            }
            val authorRow = Users.select(Users.id, Users.name, Users.avatar)
                .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
                .firstOrNull()
                ?: return@serverTransaction StoryUpdatePrivacyResult.Failed(StoryError.NotFound)
            val previousPrivacy = row[Stories.privacy]
            val previousCloseFriends = if (previousPrivacy == PRIVACY_CLOSE_FRIENDS) {
                loadCloseFriendIdsInTx(authorId)
            } else {
                null
            }
            Stories.update({ Stories.id eq storyId }) {
                it[Stories.privacy] = normalizedPrivacy
            }
            val viewed = StoryViews.select(StoryViews.viewerId)
                .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId eq actorId) }
                .limit(1)
                .any()
            val blockedIds = SocialGraphService.blockedEitherWayUserIds(authorId)
            val (viewCountsByStoryId, reactionCountsByStoryId) = loadOwnStoryEngagementCountsInTx(
                ownerId = authorId,
                ownStoryIds = listOf(storyId),
                blockedIds = blockedIds,
            )
            val response = row.toStoryItemResponse(
                authorName = authorRow[Users.name].ifBlank { authorId },
                authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
                viewed = viewed,
                viewCount = viewCountsByStoryId[storyId] ?: 0,
                reactionCount = reactionCountsByStoryId[storyId] ?: 0,
                myReaction = null,
                privacyOverride = normalizedPrivacy,
            )
            val nextCloseFriends = if (normalizedPrivacy == PRIVACY_CLOSE_FRIENDS) {
                previousCloseFriends ?: loadCloseFriendIdsInTx(authorId)
            } else {
                null
            }
            StoryUpdatePrivacyResult.Updated(
                story = response,
                previousAudience = StoryBroadcastAudience(
                    authorId = authorId,
                    privacy = previousPrivacy,
                    closeFriendIdsOverride = previousCloseFriends,
                ),
                nextAudience = StoryBroadcastAudience(
                    authorId = authorId,
                    privacy = normalizedPrivacy,
                    closeFriendIdsOverride = nextCloseFriends,
                ),
            )
        }
    }

    suspend fun deleteStory(
        storyId: String,
        actorId: String,
        nowMs: Long = clock(),
    ): StoryDeleteResult = storyImageLock.withLock {
        var mediaFilenameToDelete: String? = null
        val result = serverTransaction {
            val row = Stories.selectAll()
                .where { (Stories.id eq storyId) and (Stories.expiresAt greater nowMs) }
                .forUpdate()
                .firstOrNull()
                ?: return@serverTransaction StoryDeleteResult.Failed(StoryError.NotFound)
            val authorId = row[Stories.authorId]
            if (authorId != actorId) {
                return@serverTransaction StoryDeleteResult.Failed(StoryError.Forbidden)
            }
            val privacy = row[Stories.privacy]
            mediaFilenameToDelete = row[Stories.mediaFilename]
            val closeFriends = if (privacy == PRIVACY_CLOSE_FRIENDS) {
                loadCloseFriendIdsInTx(authorId)
            } else {
                null
            }
            StoryViews.deleteWhere { StoryViews.storyId eq storyId }
            StoryReactions.deleteWhere { StoryReactions.storyId eq storyId }
            Stories.deleteWhere { Stories.id eq storyId }
            StoryDeleteResult.Deleted(
                storyId = storyId,
                audience = StoryBroadcastAudience(
                    authorId = authorId,
                    privacy = privacy,
                    closeFriendIdsOverride = closeFriends,
                ),
            )
        }
        val filename = mediaFilenameToDelete
        if (result is StoryDeleteResult.Deleted && !filename.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                FileStorageService.deleteStoryImage(filename)
            }
        }
        result
    }

    suspend fun markViewed(
        storyId: String,
        viewerId: String,
        nowMs: Long = clock(),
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

    suspend fun listStoryViewers(
        storyId: String,
        actorId: String,
        limit: Int = MAX_VIEWERS_LIST_LIMIT,
        nowMs: Long = clock(),
    ): StoryViewersResult = serverTransaction {
        val safeLimit = limit.coerceIn(1, MAX_VIEWERS_LIST_LIMIT)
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
                val emoji = normalizeReaction(row[StoryReactions.emoji]) ?: return@mapNotNull null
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
                    .thenBy { ALLOWED_REACTION_ORDER[it.key] ?: Int.MAX_VALUE },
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

    suspend fun setReaction(
        storyId: String,
        actorId: String,
        emoji: String,
        nowMs: Long = clock(),
    ): StoryReactionResult {
        val normalizedEmoji = normalizeReaction(emoji)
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

    suspend fun removeReaction(
        storyId: String,
        actorId: String,
        nowMs: Long = clock(),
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

    suspend fun getCloseFriends(ownerId: String): List<String> = serverTransaction {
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

    suspend fun replaceCloseFriends(
        ownerId: String,
        friendIds: List<String>,
        nowMs: Long = clock(),
    ): StoryCloseFriendsReplaceResult {
        val requested = friendIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != ownerId }
            .distinct()
            .toList()
        if (requested.size > MAX_CLOSE_FRIENDS) {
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

    suspend fun purgeExpiredStories(nowMs: Long = clock()): Int = storyImageLock.withLock {
        val expiredFilenames = mutableListOf<String>()
        val removed = serverTransaction {
            val expiredRows = Stories.select(Stories.id, Stories.mediaFilename)
                .where { Stories.expiresAt lessEq nowMs }
                .map { it[Stories.id] to it[Stories.mediaFilename] }
            if (expiredRows.isEmpty()) return@serverTransaction 0
            expiredRows.mapNotNullTo(expiredFilenames) { it.second?.takeIf(String::isNotBlank) }
            var deleted = 0
            expiredRows.map { it.first }.chunked(PURGE_BATCH_SIZE).forEach { batch ->
                StoryViews.deleteWhere { StoryViews.storyId inList batch }
                StoryReactions.deleteWhere { StoryReactions.storyId inList batch }
                deleted += Stories.deleteWhere { Stories.id inList batch }
            }
            deleted
        }
        if (expiredFilenames.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                expiredFilenames.distinct().forEach { filename ->
                    FileStorageService.deleteStoryImage(filename)
                }
            }
        }
        removed
    }

    suspend fun deleteStaleUnreferencedImages(
        olderThan: Long = clock() - STORY_IMAGE_ORPHAN_GRACE_MS,
    ): Int {
        val candidates = withContext(Dispatchers.IO) {
            FileStorageService.listStaleStoryImageFiles(olderThan)
        }
        var deleted = 0
        for (filename in candidates) {
            val removed = storyImageLock.withLock {
                val unreferenced = serverTransaction {
                    Stories.select(Stories.id)
                        .where { Stories.mediaFilename eq filename }
                        .limit(1)
                        .empty()
                }
                if (!unreferenced) return@withLock false
                withContext(Dispatchers.IO) {
                    FileStorageService.deleteStoryImage(filename)
                }
            }
            if (removed) deleted += 1
        }
        return deleted
    }

    private fun ResultRow.toStoryItemResponse(
        authorName: String,
        authorAvatar: String?,
        viewed: Boolean,
        viewCount: Int?,
        reactionCount: Int?,
        myReaction: String?,
        privacyOverride: String? = null,
    ): StoryItemResponse {
        val imageUrl = this[Stories.mediaUrl]?.takeIf { it.isNotBlank() }
        val width = this[Stories.mediaWidth]
        val height = this[Stories.mediaHeight]
        val validDims = imageUrl != null && width != null && height != null && width > 0 && height > 0
        return StoryItemResponse(
            id = this[Stories.id],
            authorId = this[Stories.authorId],
            authorName = authorName,
            authorAvatar = authorAvatar,
            text = this[Stories.text],
            caption = this[Stories.caption],
            backgroundPresetId = normalizeBackgroundPreset(this[Stories.backgroundPresetId]),
            privacy = privacyOverride ?: this[Stories.privacy],
            createdAtMs = this[Stories.createdAt],
            expiresAtMs = this[Stories.expiresAt],
            viewed = viewed,
            viewCount = viewCount,
            reactionCount = reactionCount,
            myReaction = myReaction,
            mediaType = if (imageUrl != null) this[Stories.mediaType] ?: MEDIA_TYPE_IMAGE else null,
            imageUrl = imageUrl,
            mediaWidth = if (validDims) width else null,
            mediaHeight = if (validDims) height else null,
        )
    }

    private fun loadOwnStoryEngagementCountsInTx(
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
                if (normalizeReaction(row[StoryReactions.emoji]) == null) return@mapNotNull null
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

    private fun validateViewableStoryInTx(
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

    private fun isViewerAllowedForStoryRowInTx(
        row: ResultRow,
        viewerId: String,
    ): Boolean {
        val authorId = row[Stories.authorId]
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
        if (authorId in blockedIds) return false
        val privacy = row[Stories.privacy]
        return when (privacy) {
            PRIVACY_EVERYONE -> true
            PRIVACY_CONTACTS -> authorId in SocialGraphService.contactIds(viewerId)
            PRIVACY_CLOSE_FRIENDS -> StoryCloseFriends.select(StoryCloseFriends.friendId)
                .where { (StoryCloseFriends.ownerId eq authorId) and (StoryCloseFriends.friendId eq viewerId) }
                .limit(1)
                .any()
            PRIVACY_ONLY_ME -> false
            else -> false
        }
    }

    private fun loadCloseFriendIdsInTx(ownerId: String): Set<String> =
        StoryCloseFriends.select(StoryCloseFriends.friendId)
            .where { StoryCloseFriends.ownerId eq ownerId }
            .mapTo(hashSetOf()) { it[StoryCloseFriends.friendId] }

    private fun canViewStory(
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
            PRIVACY_EVERYONE -> true
            PRIVACY_CONTACTS -> authorId in contactIds
            PRIVACY_CLOSE_FRIENDS -> authorId in closeFriendOwnerIds
            PRIVACY_ONLY_ME -> false
            else -> false
        }
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60L * MINUTE_MS
        const val DEFAULT_TTL_HOURS = 24
        const val MAX_TEXT_LENGTH = 200
        const val MAX_CAPTION_LENGTH = 120
        const val MAX_STORIES_PER_AUTHOR = 20
        const val MAX_TOTAL_FEED_STORIES = 200
        const val MAX_CLOSE_FRIENDS = 500
        const val MAX_REACTION_LENGTH = 16
        const val MAX_VIEWERS_LIST_LIMIT = 100
        const val MAX_UNCLAIMED_STORY_IMAGES_PER_USER = 5
        const val STORY_IMAGE_ORPHAN_GRACE_MS = 60L * 60L * 1_000L
        const val MEDIA_TYPE_IMAGE = "IMAGE"
        const val DEFAULT_BACKGROUND_PRESET = "ocean"
        const val PRIVACY_EVERYONE = "EVERYONE"
        const val PRIVACY_CONTACTS = "CONTACTS"
        const val PRIVACY_CLOSE_FRIENDS = "CLOSE_FRIENDS"
        const val PRIVACY_ONLY_ME = "ONLY_ME"

        private const val PURGE_BATCH_SIZE = 500
        private val storyImageLock = Mutex()
        private val log = LoggerFactory.getLogger(StoryRepository::class.java)
        val TTL_HOUR_PRESETS: Set<Int> = setOf(6, 12, 24, 48)
        val ALLOWED_BACKGROUND_PRESETS: Set<String> = setOf(
            "ocean", "sunset", "forest", "midnight", "amber", "slate",
        )
        val ALLOWED_PRIVACIES: Set<String> = setOf(
            PRIVACY_EVERYONE, PRIVACY_CONTACTS, PRIVACY_CLOSE_FRIENDS, PRIVACY_ONLY_ME,
        )
        val ALLOWED_REACTIONS: List<String> = listOf("❤️", "👍", "😂", "😮", "😢", "🔥")
        private val ALLOWED_REACTION_SET: Set<String> = ALLOWED_REACTIONS.toSet()
        private val ALLOWED_REACTION_ORDER: Map<String, Int> =
            ALLOWED_REACTIONS.withIndex().associate { (index, emoji) -> emoji to index }

        private val HORIZONTAL_SPACES = Regex("[ \\t\\r]+")
        private val EXCESS_NEWLINES = Regex("\\n{3,}")
        private val ALL_WHITESPACE = Regex("\\s+")

        fun normalizeText(raw: String): String =
            raw.replace("\r\n", "\n")
                .replace(HORIZONTAL_SPACES, " ")
                .lines()
                .joinToString("\n") { it.trim() }
                .replace(EXCESS_NEWLINES, "\n\n")
                .trim()

        fun normalizeCaption(raw: String): String =
            raw.replace(ALL_WHITESPACE, " ").trim()

        fun normalizePrivacy(raw: String?): String? {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            return normalized.takeIf { it in ALLOWED_PRIVACIES }
        }

        fun normalizeReaction(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed.length > MAX_REACTION_LENGTH) return null
            return trimmed.takeIf { it in ALLOWED_REACTION_SET }
        }

        fun normalizeBackgroundPreset(raw: String?): String {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return if (normalized in ALLOWED_BACKGROUND_PRESETS) normalized else DEFAULT_BACKGROUND_PRESET
        }
    }
}
