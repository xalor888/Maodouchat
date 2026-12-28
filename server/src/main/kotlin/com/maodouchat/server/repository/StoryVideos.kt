package com.maodouchat.server.repository

import com.maodouchat.server.db.Stories
import com.maodouchat.server.db.StoryCloseFriends
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.SocialGraphService
import com.maodouchat.server.service.deleteStoryVideo
import com.maodouchat.server.service.isOwnedStoryVideoFilename
import com.maodouchat.server.service.isStoryVideoFilename
import com.maodouchat.server.service.listOwnedStoryVideoFiles
import com.maodouchat.server.service.moveValidatedStoryVideo
import com.maodouchat.server.service.validateStoryVideoFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.slf4j.LoggerFactory
import java.io.File

private val storyVideosLog = LoggerFactory.getLogger(StoryRepository::class.java)

internal suspend fun StoryRepository.uploadStoryVideoImpl(
    authorId: String,
    videoFile: File,
    durationMs: Long,
    nowMs: Long,
): StoryVideoUploadResult {
    var consumed = false
    return try {
        val validated = try {
            withContext(Dispatchers.IO) {
                FileStorageService.validateStoryVideoFile(videoFile, requestedDurationMs = durationMs)
            }
        } catch (error: IllegalArgumentException) {
            storyVideosLog.warn("Story video upload rejected for user {}: {}", authorId, error.message)
            return StoryVideoUploadResult.Failed(StoryError.InvalidVideo)
        }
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
                val unclaimedCount = FileStorageService.listOwnedStoryVideoFiles(authorId)
                    .count { it !in claimedFilenames }
                if (unclaimedCount >= StoryRepository.MAX_UNCLAIMED_STORY_VIDEOS_PER_USER) {
                    return@serverTransaction StoryError.VideoQuotaExceeded
                }
                null
            }
            if (quotaError != null) {
                return@withLock StoryVideoUploadResult.Failed(quotaError)
            }
            consumed = true
            val saved = withContext(Dispatchers.IO) {
                FileStorageService.moveValidatedStoryVideo(videoFile, validated, authorId)
            }
            StoryVideoUploadResult.Uploaded(saved)
        }
    } finally {
        if (!consumed) {
            withContext(NonCancellable + Dispatchers.IO) {
                videoFile.takeIf { it.exists() }?.delete()
            }
        }
    }
}

internal suspend fun StoryRepository.deleteUnclaimedStoryVideoImpl(
    filename: String,
    userId: String,
): Boolean {
    if (!FileStorageService.isOwnedStoryVideoFilename(filename, userId)) return false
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
            FileStorageService.deleteStoryVideo(filename)
        }
    }
}

internal suspend fun StoryRepository.resolveViewableVideoStoryImpl(
    filename: String,
    viewerId: String,
    nowMs: Long,
): StoryVideoAccessResult {
    if (!FileStorageService.isStoryVideoFilename(filename)) return StoryVideoAccessResult.NotFound
    return serverTransaction {
        val row = Stories.selectAll()
            .where {
                (Stories.mediaFilename eq filename) and
                    (Stories.mediaType eq StoryRepository.MEDIA_TYPE_VIDEO) and
                    (Stories.expiresAt greater nowMs)
            }
            .firstOrNull()
            ?: return@serverTransaction StoryVideoAccessResult.NotFound
        val authorId = row[Stories.authorId]
        val authorActive = Users.select(Users.id)
            .where { (Users.id eq authorId) and Users.deletedAt.isNull() }
            .limit(1)
            .any()
        if (!authorActive) return@serverTransaction StoryVideoAccessResult.NotFound
        val storyId = row[Stories.id]
        if (authorId == viewerId) {
            return@serverTransaction StoryVideoAccessResult.Allowed(storyId, filename)
        }
        val blockedIds = SocialGraphService.blockedEitherWayUserIds(viewerId)
        if (authorId in blockedIds) return@serverTransaction StoryVideoAccessResult.Forbidden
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
        if (visible) StoryVideoAccessResult.Allowed(storyId, filename) else StoryVideoAccessResult.Forbidden
    }
}
