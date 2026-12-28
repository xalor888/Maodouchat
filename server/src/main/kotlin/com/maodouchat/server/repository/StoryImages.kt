package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.decodeValidatedStoryImage
import com.maodouchat.server.service.deleteStoryImage
import com.maodouchat.server.service.isOwnedStoryImageFilename
import com.maodouchat.server.service.isStoryImageFilename
import com.maodouchat.server.service.listOwnedStoryImageFiles
import com.maodouchat.server.service.saveDecodedStoryImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.slf4j.LoggerFactory

private val storyImagesLog = LoggerFactory.getLogger(StoryRepository::class.java)

internal suspend fun StoryRepository.uploadStoryImageImpl(
    authorId: String,
    base64Data: String,
    nowMs: Long,
): StoryImageUploadResult {
    if (base64Data.isBlank()) return StoryImageUploadResult.Failed(StoryError.InvalidImage)
    val decoded = try {
        withContext(Dispatchers.IO) {
            FileStorageService.decodeValidatedStoryImage(base64Data)
        }
    } catch (error: IllegalArgumentException) {
        storyImagesLog.warn("Story image upload rejected for user {}: {}", authorId, error.message)
        return StoryImageUploadResult.Failed(StoryError.InvalidImage)
    }
    var consumed = false
    return try {
        StoryRepository.storyImageLock.withLock {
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
                if (activeCount >= StoryRepository.MAX_STORIES_PER_AUTHOR) {
                    return@serverTransaction StoryError.LimitReached
                }
                val claimedFilenames = Stories.select(Stories.mediaFilename)
                    .where { (Stories.authorId eq authorId) and Stories.mediaFilename.isNotNull() }
                    .mapNotNullTo(hashSetOf()) { it[Stories.mediaFilename] }
                val unclaimedCount = FileStorageService.listOwnedStoryImageFiles(authorId)
                    .count { it !in claimedFilenames }
                if (unclaimedCount >= StoryRepository.MAX_UNCLAIMED_STORY_IMAGES_PER_USER) {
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

internal suspend fun StoryRepository.deleteUnclaimedStoryImageImpl(
    filename: String,
    userId: String,
): Boolean {
    if (!FileStorageService.isOwnedStoryImageFilename(filename, userId)) return false
    return StoryRepository.storyImageLock.withLock {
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

internal suspend fun StoryRepository.resolveViewableImageStoryImpl(
    filename: String,
    viewerId: String,
    nowMs: Long,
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
            StoryRepository.PRIVACY_EVERYONE -> true
            StoryRepository.PRIVACY_CONTACTS -> authorId in SocialGraphService.contactIds(viewerId)
            StoryRepository.PRIVACY_CLOSE_FRIENDS -> StoryCloseFriends.select(StoryCloseFriends.friendId)
                .where { (StoryCloseFriends.ownerId eq authorId) and (StoryCloseFriends.friendId eq viewerId) }
                .limit(1)
                .any()
            StoryRepository.PRIVACY_ONLY_ME -> false
            else -> false
        }
        if (visible) StoryImageAccessResult.Allowed(storyId, filename) else StoryImageAccessResult.Forbidden
    }
}
