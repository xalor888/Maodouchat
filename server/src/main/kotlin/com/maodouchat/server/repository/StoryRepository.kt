package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.StoryViews
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.StoriesFeedResponse
import com.maodouchat.server.model.StoryItemResponse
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
import org.jetbrains.exposed.sql.count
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
        val viewCountsByStoryId = if (ownStoryIds.isEmpty()) {
            emptyMap()
        } else {
            val viewCountExpr = StoryViews.viewerId.count()
            StoryViews.select(StoryViews.storyId, viewCountExpr)
                .where { (StoryViews.storyId inList ownStoryIds) and (StoryViews.viewerId neq viewerId) }
                .groupBy(StoryViews.storyId)
                .associate { row -> row[StoryViews.storyId] to row[viewCountExpr].toInt() }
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
            val viewCount = StoryViews.select(StoryViews.viewerId)
                .where { (StoryViews.storyId eq storyId) and (StoryViews.viewerId neq actorId) }
                .count()
                .toInt()
            val response = row.toStoryItemResponse(
                authorName = authorRow[Users.name].ifBlank { authorId },
                authorAvatar = authorRow[Users.avatar]?.takeIf { it.isNotBlank() },
                viewed = viewed,
                viewCount = viewCount,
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
            mediaType = if (imageUrl != null) this[Stories.mediaType] ?: MEDIA_TYPE_IMAGE else null,
            imageUrl = imageUrl,
            mediaWidth = if (validDims) width else null,
            mediaHeight = if (validDims) height else null,
        )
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
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
        if (authorId in blockedIds) return null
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
        return if (visible) authorId else null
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

        fun normalizeBackgroundPreset(raw: String?): String {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return if (normalized in ALLOWED_BACKGROUND_PRESETS) normalized else DEFAULT_BACKGROUND_PRESET
        }
    }
}
